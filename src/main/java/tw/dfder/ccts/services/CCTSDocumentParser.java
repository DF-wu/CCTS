package tw.dfder.ccts.services;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Constructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.reader.UnicodeReader;
import org.yaml.snakeyaml.representer.Representer;
import tw.dfder.ccts.configuration.ServiceConfigure;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.cctsdocumentmodel.CCTSDocument;
import tw.dfder.ccts.entity.cctsdocumentmodel.NextState;
import tw.dfder.ccts.entity.cctsdocumentmodel.SimpleState;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSDocumentError;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class CCTSDocumentParser {
    static final int MAX_STATES = 256;
    static final int MAX_DELIVERIES = 2048;
    private static final int MAX_PATHS = 1024;
    private static final int MAX_YAML_CODE_POINTS = 256 * 1024;
    private static final int MAX_MODEL_FILES = 16;
    private static final int MAX_MODEL_BYTES_PER_RUN = 1024 * 1024;

    private final ServiceConfigure serviceConfigure;

    public CCTSDocumentParser(ServiceConfigure serviceConfigure) {
        this.serviceConfigure = serviceConfigure;
    }

    public CCTSStatusCode parseDocuments(CCTSTest test) {
        Resource[] resources = serviceConfigure.cctsFiles;
        if (resources.length == 0) {
            test.addDocumentError(new CCTSDocumentError("Model configuration",
                    CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR, "No CCTS model files matched the configured location."));
            return CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR;
        }
        if (resources.length > MAX_MODEL_FILES) {
            test.addDocumentError(new CCTSDocumentError("Model configuration", CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR,
                    "A verification run can load at most 16 model files."));
            return CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR;
        }

        ArrayList<CCTSDocument> documents = new ArrayList<>();
        Map<String, String> modelFilesByTitle = new HashMap<>();
        CCTSStatusCode status = CCTSStatusCode.ALLGREEN;
        int remainingModelBytes = MAX_MODEL_BYTES_PER_RUN;
        for (Resource resource : Arrays.stream(resources).sorted(Comparator.comparing(Resource::getDescription)).toList()) {
            String filename = resource.getFilename();
            if (filename == null) {
                filename = resource.getDescription();
            }
            try (InputStream input = resource.getInputStream()) {
                byte[] source = input.readNBytes(remainingModelBytes + 1);
                if (source.length > remainingModelBytes) {
                    test.addDocumentError(new CCTSDocumentError(filename, CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR,
                            "Model files for a verification run may use at most 1 MiB in total."));
                    return CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR;
                }
                remainingModelBytes -= source.length;
                CCTSDocument document = readModel(source);
                documents.add(document);
                String title = document.getTitle();
                if (title != null && !title.isBlank()) {
                    String firstFilename = modelFilesByTitle.putIfAbsent(title, filename);
                    if (firstFilename != null) {
                        test.setDuplicatedTitle(true);
                        test.addDocumentError(new CCTSDocumentError(filename,
                                CCTSStatusCode.CCTSDOCUMENT_DUPLICATED_TITLE_ERROR,
                                "Model title '" + title + "' is also declared in " + firstFilename + "."));
                        if (status == CCTSStatusCode.ALLGREEN) {
                            status = CCTSStatusCode.CCTSDOCUMENT_DUPLICATED_TITLE_ERROR;
                        }
                    }
                }
            } catch (IOException | YAMLException e) {
                status = CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR;
                String message = e.getMessage() == null ? "Could not read model." : e.getMessage();
                test.addDocumentError(new CCTSDocumentError(filename,
                        CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR, message.substring(0, Math.min(message.length(), 2048))));
            }
        }
        if (status == CCTSStatusCode.ALLGREEN) {
            test.addDocuments(documents);
        }
        return status;
    }

    private CCTSDocument readModel(byte[] source) {
        LoaderOptions loader = new LoaderOptions();
        loader.setTagInspector(tag -> false);
        loader.setAllowDuplicateKeys(false);
        loader.setMaxAliasesForCollections(0);
        loader.setCodePointLimit(MAX_YAML_CODE_POINTS);
        DumperOptions dumper = new DumperOptions();
        Yaml yaml = new Yaml(new Constructor(CCTSDocument.class, loader), new Representer(dumper), dumper, loader);

        // SnakeYAML's collection limit excludes scalar aliases, which can expand a small model on persistence.
        for (var event : yaml.parse(new UnicodeReader(new ByteArrayInputStream(source)))) {
            if (event instanceof AliasEvent) {
                throw new YAMLException("YAML aliases are not supported. Write the referenced value explicitly.");
            }
        }
        CCTSDocument document = yaml.loadAs(new ByteArrayInputStream(source), CCTSDocument.class);
        if (document == null) {
            throw new YAMLException("CCTS model is empty.");
        }
        return document;
    }

    public static CCTSStatusCode pathFinder(CCTSDocument document, SimpleState start, ArrayList<NextState> prefix,
                                            ArrayList<ArrayList<NextState>> paths) {
        if (start == null) {
            return CCTSStatusCode.CCTSDOCUMENT_STATE_NAME_NOT_FOUND;
        }
        if (document.getStates().size() > MAX_STATES) {
            return CCTSStatusCode.GRAPH_COMPLEXITY_LIMIT_EXCEEDED;
        }

        Map<String, SimpleState> statesByName = new HashMap<>();
        for (SimpleState state : document.getStates()) {
            statesByName.put(state.getStateName(), state);
        }
        Set<String> active = prefix.stream().map(NextState::getStateName).collect(Collectors.toSet());
        active.remove(start.getStateName());
        Set<String> reached = new HashSet<>();
        ArrayList<ArrayList<NextState>> found = new ArrayList<>();
        CCTSStatusCode code = collectPaths(start, statesByName, active, reached, new ArrayList<>(prefix), found);
        if (code != CCTSStatusCode.ALLGREEN) {
            return code;
        }
        if (prefix.isEmpty() && reached.size() != statesByName.size()) {
            return CCTSStatusCode.CCTSDOCUMENT_ERROR_STATE_NOT_REACHABLE;
        }
        if (found.isEmpty()) {
            return CCTSStatusCode.NO_VALID_PATH_FOUND;
        }

        paths.addAll(found);
        return CCTSStatusCode.ALLGREEN;
    }

    private static CCTSStatusCode collectPaths(SimpleState state, Map<String, SimpleState> statesByName,
                                               Set<String> active, Set<String> reached, ArrayList<NextState> path,
                                               ArrayList<ArrayList<NextState>> paths) {
        if (!active.add(state.getStateName())) {
            return CCTSStatusCode.CYCLIC_PATH_FOUND;
        }
        reached.add(state.getStateName());

        if (state.isEnd()) {
            if (path.isEmpty()) {
                return CCTSStatusCode.NO_VALID_PATH_FOUND;
            }
            if (paths.size() == MAX_PATHS) {
                return CCTSStatusCode.GRAPH_COMPLEXITY_LIMIT_EXCEEDED;
            }
            paths.add(new ArrayList<>(path));
        } else {
            for (NextState delivery : outgoing(state)) {
                SimpleState target = statesByName.get(delivery.getStateName());
                if (target == null) {
                    return CCTSStatusCode.CCTSDOCUMENT_STATE_NAME_NOT_FOUND;
                }
                path.add(delivery);
                CCTSStatusCode code = collectPaths(target, statesByName, active, reached, path, paths);
                path.remove(path.size() - 1);
                if (code != CCTSStatusCode.ALLGREEN) {
                    return code;
                }
            }
        }

        active.remove(state.getStateName());
        return CCTSStatusCode.ALLGREEN;
    }

    static List<NextState> outgoing(SimpleState state) {
        if (state.getNextState() != null) {
            return List.of(state.getNextState());
        }
        return state.getOptions() == null ? List.of() : state.getOptions();
    }

    public static HashSet<String> findAllParticipants(CCTSDocument document) {
        HashSet<String> participants = new HashSet<>();
        for (NextState delivery : findDeliveryList(document)) {
            participants.add(delivery.getProvider());
            participants.add(delivery.getConsumer());
        }
        return participants;
    }

    public static String path2StringName(ArrayList<NextState> path) {
        return path.stream()
                .map(CCTSDocumentParser::deliveryLabel)
                .collect(Collectors.joining(" -> "));
    }

    static String deliveryLabel(NextState delivery) {
        return delivery.getStateName() + " [" + delivery.getTestCaseId() + "]";
    }

    public static ArrayList<NextState> findDeliveryList(CCTSDocument document) {
        ArrayList<NextState> deliveries = new ArrayList<>();
        for (SimpleState state : document.getStates()) {
            deliveries.addAll(outgoing(state));
        }
        return deliveries;
    }
}

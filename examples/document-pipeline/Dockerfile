FROM python:3.13.13-alpine@sha256:420cd0bf0f3998275875e02ecd5808168cf0843cbb4d3c536432f729247b2acc
WORKDIR /workspace
COPY requirements.txt /tmp/document-pipeline-requirements.txt
RUN pip install --no-cache-dir --only-binary=:all: --require-hashes -r /tmp/document-pipeline-requirements.txt
ENV PACT_DO_NOT_TRACK=true PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
USER 65532:65532

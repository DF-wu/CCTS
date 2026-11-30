db.createUser({
    user: process.env.CCTS_MONGO_USERNAME,
    pwd: process.env.CCTS_MONGO_PASSWORD,
    roles: [{ role: "readWrite", db: db.getName() }],
});

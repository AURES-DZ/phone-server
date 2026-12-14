package dev.phoneserver

/**
 * Ready-to-use database connection values for the apps that take one, built only from what is
 * actually installed: host `127.0.0.1`, the module's real port, its generated user/password and a
 * default database. Never guesses — a module that is not a database returns null.
 */
object DatabasePresetCore {
    class Preset(
        val host: String,
        val port: Int,
        val user: String,
        val password: String,
        val database: String,
        val dsn: String,
    )

    fun preset(id: String, name: String, port: Int, password: String): Preset? = when (id) {
        "mariadb" -> Preset("127.0.0.1", port, "root", password, "",
            "mysql://root:$password@127.0.0.1:$port/")
        "postgres" -> Preset("127.0.0.1", port, "postgres", password, "postgres",
            "postgresql://postgres:$password@127.0.0.1:$port/postgres")
        else -> null
    }
}
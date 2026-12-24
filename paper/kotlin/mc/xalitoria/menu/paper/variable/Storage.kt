package mc.xalitoria.menu.paper.variable

import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.config.DatabaseType
import com.xalitoria.util.config.databaseType
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.migration.jdbc.MigrationUtils
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * The variables as rows. [scope] is `#global` or a player's id; [expiry] is epoch milliseconds, null for never. A removed
 * variable stays as a row with [deleted] set for a while, so the other servers hear of it; every change gets the next
 * [rev], which is what they ask for ("everything after the last one I saw").
 */
class VariableTable(name: String) : Table(name) {
    val scope = varchar("scope", 40)
    val key = varchar("name", 128)
    val value = text("value")
    val expiry = long("expiry").nullable()
    val deleted = bool("deleted").default(false)
    val rev = long("rev").default(0)
    val updated = long("updated").default(0)

    override val primaryKey = PrimaryKey(scope, key)
}

/**
 * The one row that counts the revisions. A writer bumps it first and keeps the row locked until it commits, so writers
 * take turns and the revisions become visible in order: nobody polling can miss a lower one that commits later.
 */
class RevisionTable(name: String) : Table(name) {
    val id = integer("id")
    val rev = long("rev")

    override val primaryKey = PrimaryKey(id)
}

/**
 * A HikariCP pool and the Exposed [Database] on it. Making one never waits for the database: the pool starts empty, and
 * [attach] (which does) is called when it is time to find out whether it is there.
 */
class Storage private constructor(val source: HikariDataSource, prefix: String) : AutoCloseable {
    private val variableTable = prefix + "variable"
    val variables = VariableTable(variableTable)
    val revision = RevisionTable(prefix + "revision")

    lateinit var database: Database
        private set

    /** Connects and brings the tables up to date. Blocks until the database answers, or fails; may be called again after a failure. */
    @Synchronized
    fun attach() {
        if (!::database.isInitialized) database = Database.connect(source)
        transaction(database) {
            MigrationUtils.statementsRequiredForDatabaseMigration(variables, revision, withLogs = false).forEach { exec(it) }
            revision.insertIgnore {
                it[id] = ROW
                it[rev] = 0
            }
        }
        // By hand: the migration does not see this index again on SQLite and would try to make it on every start, and
        // MySQL has no "if not exists" for it.
        try {
            transaction(database) { exec("CREATE INDEX ${variableTable}_rev ON $variableTable (rev)") }
        } catch (e: Exception) {
            val message = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase()
            if ("exist" !in message && "duplicate" !in message) throw e
        }
    }

    override fun close() = source.close()

    companion object {
        const val ROW = 1

        /** The SQLite file [config] names, under [folder]. */
        fun sqlite(folder: Path, config: DatabaseConfig): Storage {
            DatabaseConfig.checkPrefix(config.tablePrefix)
            val filename = config.sqlite.filename
            require(filename.isNotBlank() && '?' !in filename) { "database.sqlite.filename must be a valid relative path without '?'" }
            val base = folder.toAbsolutePath().normalize()
            val dbPath = base.resolve(filename).normalize()
            require(dbPath.startsWith(base) && dbPath != base) { "database.sqlite.filename must stay inside the plugin data folder" }
            dbPath.parent?.createDirectories()
            val hikari = HikariConfig().apply {
                jdbcUrl = "jdbc:sqlite:$dbPath"
                driverClassName = "org.sqlite.JDBC"
                // SQLite takes one writer at a time.
                maximumPoolSize = 1
                poolName = "XaliMenu-SQLite"
            }
            return Storage(HikariDataSource(hikari), config.tablePrefix)
        }

        /**
         * The MariaDB, MySQL or PostgreSQL database [config] names, through the driver of that name: Exposed picks its
         * SQL by the driver, and MariaDB asked questions of MySQL's dialect does not know the answers to. The pool is
         * made without a connection: a host that is down is found out by [attach].
         */
        fun remote(config: DatabaseConfig): Storage {
            DatabaseConfig.checkPrefix(config.tablePrefix)
            val remote = config.remote
            val type = config.databaseType
            val hikari = HikariConfig().apply {
                jdbcUrl = remote.jdbcUrl(type)
                driverClassName = remote.driverClass(type)
                username = remote.username
                password = remote.password
                maximumPoolSize = remote.poolSize.coerceAtLeast(1)
                minimumIdle = maximumPoolSize.coerceAtMost(2)
                // Not failing when the pool is made is what keeps the server from waiting on a database that is down.
                initializationFailTimeout = -1
                connectionTimeout = 5_000
                keepaliveTime = 60_000
                poolName = "XaliMenu-Database"
                if (type == DatabaseType.POSTGRESQL) addDataSourceProperty("reWriteBatchedInserts", "true")
            }
            return Storage(HikariDataSource(hikari), config.tablePrefix)
        }

        /** Variables on a pool of the caller's making. */
        fun of(source: HikariDataSource, prefix: String): Storage {
            DatabaseConfig.checkPrefix(prefix)
            return Storage(source, prefix)
        }
    }
}

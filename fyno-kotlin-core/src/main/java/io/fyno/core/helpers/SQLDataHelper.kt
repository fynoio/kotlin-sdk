package io.fyno.core.helpers

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import io.fyno.core.RequestHandler
import io.fyno.core.utils.Logger

class Config(
    var key: String? = null,
    var value: String? = null,
    var id: Int?=null
)

class SQLDataHelper(private val context: Context?) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
    @Volatile
    private var dbInstance: SQLiteDatabase? = null
    private val lock = Any()
    
    // Get database lazily with proper synchronization
    private val db: SQLiteDatabase
        get() {
            return dbInstance ?: synchronized(lock) {
                dbInstance ?: writableDatabase.also { dbInstance = it }
            }
        }

    override fun onCreate(db: SQLiteDatabase) {
        Log.i(TAG, "onCreate: Creating Fyno databases");
        val createTableQuery = "CREATE TABLE IF NOT EXISTS api_responses (id INTEGER PRIMARY KEY, data TEXT)"
        val query =
            "CREATE TABLE IF NOT EXISTS $TABLENAME_config ($config_Id INTEGER PRIMARY KEY AUTOINCREMENT,$config_Key TEXT ,$config_Value TEXT );"
        val createReqTableQuery = """
            CREATE TABLE IF NOT EXISTS $REQ_TABLE_NAME (
                $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_URL TEXT,
                $COLUMN_POST_DATA TEXT,
                $COLUMN_METHOD TEXT,
                $COLUMN_LAST_PROCESSED_AT TIMESTAMP,
                $COLUMN_STATUS TEXT DEFAULT 'not_processed'
            )
        """.trimIndent()

        val createCBTableQuery = """
            CREATE TABLE IF NOT EXISTS $CB_TABLE_NAME (
                $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_URL TEXT,
                $COLUMN_POST_DATA TEXT,
                $COLUMN_METHOD TEXT,
                $COLUMN_LAST_PROCESSED_AT TIMESTAMP,
                $COLUMN_STATUS TEXT DEFAULT 'not_processed'
            )
        """.trimIndent()

        try {
            db.execSQL(query)
            db.execSQL(createTableQuery)
            db.execSQL(createReqTableQuery)
            db.execSQL(createCBTableQuery)
        } catch (e: Exception) {
            Logger.e("db", "onCreate - $e", e)
        }
    }

    override fun close() {
        synchronized(lock) {
            dbInstance?.close()
            dbInstance = null
        }
        super.close()
    }

    fun updateStatusAndLastProcessedTime(id:Int?, tableName: String,status:String){
        if (!doesTableExist(db, REQ_TABLE_NAME) || !doesTableExist(db, CB_TABLE_NAME)) {
            Logger.i(TAG, "Creating tables in updateStatusAndLastProcessedTime")
            this.onCreate(db);
        }
        if(id == 0) {
            return
        }
        val contentValues = ContentValues().apply {
            put(COLUMN_STATUS, status)
            put(COLUMN_LAST_PROCESSED_AT, getCurrentTimestamp())
        }

        val whereClause = "$COLUMN_ID = ?"
        val whereArgs = arrayOf(id.toString())

        executeDbOperation({ database ->
            database.update(tableName, contentValues, whereClause, whereArgs)
        }, 0)
    }

    /** Rows left in 'processing' by a dead process; callers hold the single drain lock. */
    fun recoverStuck(tableName: String) {
        executeDbOperation({ database ->
            database.update(tableName, ContentValues().apply { put(COLUMN_STATUS, "not_processed") }, "$COLUMN_STATUS = ?", arrayOf("processing"))
        }, 0)
    }

    fun pendingCount(): Int = executeDbOperation({ database ->
        listOf(REQ_TABLE_NAME, CB_TABLE_NAME).sumOf { t ->
            database.rawQuery("SELECT COUNT(*) FROM $t", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }
    }, 0)

    /** Oldest queued row as (id, request), or null. The cursor is closed before returning. */
    fun nextRequest(tableName: String): Pair<Int, RequestHandler.Request>? =
        getNextRequest(tableName)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val post = c.getString(c.getColumnIndexOrThrow(COLUMN_POST_DATA))
            c.getInt(c.getColumnIndexOrThrow(COLUMN_ID)) to RequestHandler.Request(
                c.getString(c.getColumnIndexOrThrow(COLUMN_URL)),
                post?.let { org.json.JSONObject(it) },
                c.getString(c.getColumnIndexOrThrow(COLUMN_METHOD))
            )
        }

    private fun getCurrentTimestamp(): Long {
        return System.currentTimeMillis()
    }

    // Queued requests must survive upgrades: only add schema here, never drop.
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    private fun insert_config(table_model_obj: Config) {
        if (!this.doesTableExist(db, REQ_TABLE_NAME) || !this.doesTableExist(db, CB_TABLE_NAME)) {
            Logger.w(TAG, "Creating tables in ate")
            this.onCreate(db);
        }
        val contentValues = ContentValues()
        contentValues.put(config_Key, table_model_obj.key)
        contentValues.put(config_Value, table_model_obj.value)
        try {
            db.insert(TABLENAME_config, null, contentValues)
        } catch (e: Exception) {
            Logger.e("db", "insert_config - $e", e)
        }
    }

    fun insertRequest(request:RequestHandler.Request, tableName:String, id: Int? = 0){
        if (!doesTableExist(db, REQ_TABLE_NAME) || !doesTableExist(db, CB_TABLE_NAME)) {
            Logger.i(TAG, "Creating tables in insertRequest")
            this.onCreate(db);
        }
        val values = ContentValues().apply {
            put(COLUMN_URL, request.url)
            put(COLUMN_POST_DATA, request.postData?.toString())
            put(COLUMN_METHOD, request.method)
            put(COLUMN_LAST_PROCESSED_AT, getCurrentTimestamp())
        }

        if (id != 0){
            values.put(COLUMN_ID, id)
        }

        executeDbOperation({ database ->
            database.insert(tableName, null, values)
        }, -1L)
    }

    fun deleteRequestByID(id:Int?, tableName: String){
        if (!doesTableExist(db, REQ_TABLE_NAME) || !doesTableExist(db, CB_TABLE_NAME)) {
            Logger.i(TAG, "Creating tables in deleteRequestByID")
            this.onCreate(db);
        }
        if(id == 0) {
            return
        }
        
        executeDbOperation({ database ->
            database.delete(tableName,"$COLUMN_ID = ?", arrayOf(id.toString()))
        }, 0)
    }

    fun getNextRequest(tableName: String): Cursor? {
        if (!doesTableExist(db, REQ_TABLE_NAME) || !doesTableExist(db, CB_TABLE_NAME)) {
            Logger.i(TAG, "Creating tables in getNextRequest")
            this.onCreate(db);
        }
        
        return executeDbOperation({ database ->
            database.query(
                tableName,
                null,
                "$COLUMN_STATUS = ?",
                arrayOf("not_processed"),
                null,
                null,
                "$COLUMN_ID ASC",
                "1"
            )
        }, null)
    }

    fun insertConfigByKey(table_model_obj: Config) {
        if (!this.doesTableExist(db, REQ_TABLE_NAME) || !this.doesTableExist(db, CB_TABLE_NAME)) {
            Logger.i(TAG, "Creating tables in insertConfigByKey")
            this.onCreate(db);
        }
        var c: Cursor? = null
        try {
            val q1 =
                " SELECT * FROM " + TABLENAME_config + " where " + config_Key + " ='" + table_model_obj.key + "'"
            c = db.rawQuery(q1, null)
            if (c != null && c.count > 0) {
                if (c.moveToFirst()) {
                    val contentValues = ContentValues()
                    contentValues.put(config_Value, table_model_obj.value)
                    try {
                        db.update(TABLENAME_config,
                            contentValues,
                            "$config_Key= ? ",
                            arrayOf(table_model_obj.key))
                    } catch (e: Exception) {
                        Logger.d("db", "insert_configByKey - $e")
                    }
                }
            } else {
                c.close()
                insert_config(table_model_obj)
            }
        } catch (e: Exception) {
            Logger.e("db", "insert_configByKey - $e", e)
        } finally {
            c?.close()
        }
    }


    fun getConfigByKey(key: String): Config {
        if (!this.doesTableExist(db, REQ_TABLE_NAME) || !this.doesTableExist(db, CB_TABLE_NAME)) {
            Logger.i(TAG, "Creating tables in getConfigByKey")
            this.onCreate(db);
        }
        val log = Config()
        var c: Cursor? = null
        try {
            val query =
                "select * from $TABLENAME_config where $config_Key ='$key'"
            c = db.rawQuery(query, null)
            if (c != null && c.moveToNext()) {
                do {
                    log.id = (c.getInt(c.getColumnIndexOrThrow(config_Id)))
                    log.key = (c.getString(c.getColumnIndexOrThrow(config_Key)))
                    log.value = (c.getString(c.getColumnIndexOrThrow(config_Value)))
                } while (c.moveToNext())
            }
            c.close()
        } catch (e: Exception) {
            Logger.e("db", "getConfigByKey - $e", e)
        } finally {
            c?.close()
        }
        return log
    }

    fun deleteAllConfigs() {
            if (!this.doesTableExist(db, REQ_TABLE_NAME) || !this.doesTableExist(db, CB_TABLE_NAME)) {
                Logger.i(TAG, "Creating tables in deleteAllConfigs")
                this.onCreate(db);
            }
        try {
            db.execSQL("DELETE FROM $TABLENAME_config")
        } catch (e: Exception) {
            Logger.e("db", "deleteAllConfigs - $e", e)
        }
    }

    private fun doesTableExist(db: SQLiteDatabase, tableName: String): Boolean {
        var cursor: Cursor? = null
        try {
            cursor = db.rawQuery(
                "select DISTINCT tbl_name from sqlite_master where tbl_name = ?",
                arrayOf(tableName)
            )
            return cursor != null && cursor.count > 0
        } catch (e: Exception) {
            Logger.e(TAG, "doesTableExist - $e", e)
            return false
        } finally {
            cursor?.close()
        }
    }

    companion object {
        @Volatile private var instance: SQLDataHelper? = null

        /** Test-only: drops the process-wide instance so each test gets a fresh database. */
        internal fun resetForTests() = synchronized(this) { instance?.close(); instance = null }

        /** One helper (one connection) per process; never close it. */
        fun get(context: Context?): SQLDataHelper = instance ?: synchronized(this) {
            instance ?: SQLDataHelper(context?.applicationContext).also { instance = it }
        }

        private const val DATABASE_NAME = "fyno.db"
        private const val DATABASE_VERSION = 1
        private const val TABLENAME_config = "config"
        private const val config_Id = "id"
        private const val config_Key = "key_name"
        private const val config_Value = "value"
        private const val TAG = "database_log"
        const val REQ_TABLE_NAME = "requests"
        const val CB_TABLE_NAME = "callbacks"
        const val COLUMN_ID = "id"
        const val COLUMN_URL = "url"
        const val COLUMN_POST_DATA = "post_data"
        const val COLUMN_METHOD = "method"
        const val COLUMN_LAST_PROCESSED_AT = "last_processed_at"
        const val COLUMN_STATUS = "status"
    }
    
    /**
     * Execute a database operation safely with proper error handling
     */
    private fun <T> executeDbOperation(operation: (SQLiteDatabase) -> T, defaultValue: T): T {
        return try {
            synchronized(lock) {
                val database = db
                operation(database)
            }
        } catch (e: Exception) {
            Logger.e(TAG, "Database operation failed: ${e.message}", e)
            defaultValue
        }
    }
}

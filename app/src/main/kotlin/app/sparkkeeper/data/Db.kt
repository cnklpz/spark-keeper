package app.sparkkeeper.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 本地数据库。所有方法都是同步的，调用方负责放到后台线程（见 [Repo]）。
 * 表结构改动时：加 DB_VERSION，在 onUpgrade 里按版本号逐步升级，不要删表重建。
 */
open class Db(context: Context, name: String? = "spark.db") : SQLiteOpenHelper(context, name, null, DB_VERSION) {

  override fun onConfigure(db: SQLiteDatabase) {
    db.setForeignKeyConstraintsEnabled(true)
  }

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE accounts (
        id            INTEGER PRIMARY KEY AUTOINCREMENT,
        name          TEXT NOT NULL,
        nickname      TEXT,
        status        TEXT NOT NULL DEFAULT 'NEW',
        enabled       INTEGER NOT NULL DEFAULT 1,
        last_login_at INTEGER,
        last_sync_at  INTEGER,
        created_at    INTEGER NOT NULL,
        douyin_uid    TEXT
      )
      """
    )
    db.execSQL(
      """
      CREATE TABLE friends (
        id               INTEGER PRIMARY KEY AUTOINCREMENT,
        account_id       INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
        key              TEXT NOT NULL,
        ext_id           TEXT,
        is_group         INTEGER NOT NULL DEFAULT 0,
        dup_name         INTEGER NOT NULL DEFAULT 0,
        name             TEXT NOT NULL,
        streak_days      INTEGER,
        spark_state      TEXT NOT NULL DEFAULT 'UNKNOWN',
        enabled          INTEGER NOT NULL DEFAULT 0,
        custom_message   TEXT,
        last_sent_day    TEXT,
        last_status      TEXT,
        last_error       TEXT,
        last_attempt_day TEXT,
        missing          INTEGER NOT NULL DEFAULT 0,
        group_short_id   TEXT,
        group_ticket     TEXT,
        UNIQUE (account_id, key)
      )
      """
    )
    db.execSQL(
      """
      CREATE TABLE messages (
        id         INTEGER PRIMARY KEY AUTOINCREMENT,
        text       TEXT NOT NULL,
        enabled    INTEGER NOT NULL DEFAULT 1,
        created_at INTEGER NOT NULL
      )
      """
    )
    db.execSQL(
      """
      CREATE TABLE runs (
        id          INTEGER PRIMARY KEY AUTOINCREMENT,
        account_id  INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
        day         TEXT NOT NULL,
        status      TEXT NOT NULL,
        started_at  INTEGER NOT NULL,
        finished_at INTEGER,
        total       INTEGER NOT NULL DEFAULT 0,
        ok          INTEGER NOT NULL DEFAULT 0,
        fail        INTEGER NOT NULL DEFAULT 0,
        uncertain   INTEGER NOT NULL DEFAULT 0,
        error       TEXT
      )
      """
    )
    db.execSQL(
      """
      CREATE TABLE run_items (
        id          INTEGER PRIMARY KEY AUTOINCREMENT,
        run_id      INTEGER NOT NULL REFERENCES runs(id) ON DELETE CASCADE,
        friend_id   INTEGER,
        friend_name TEXT NOT NULL,
        message     TEXT NOT NULL,
        status      TEXT NOT NULL,
        error       TEXT,
        at          INTEGER NOT NULL
      )
      """
    )
    db.execSQL("CREATE INDEX run_items_run ON run_items (run_id)")
    db.execSQL("CREATE INDEX friends_account ON friends (account_id)")
    createSentDays(db)
    val now = System.currentTimeMillis()
    for (text in DEFAULT_MESSAGES) {
      db.insert("messages", null, ContentValues().apply { put("text", text); put("created_at", now) })
    }
  }

  /**
   * 每个会话最近一次"已处理"（发出或未确认）的日期，按会话键存，和好友行分开：
   * 好友被移除后又同步回来，新行从这里接上当天的防重记录。删账号时随账号一起删。
   */
  private fun createSentDays(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS sent_days (
        account_id INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
        key        TEXT NOT NULL,
        day        TEXT NOT NULL,
        PRIMARY KEY (account_id, key)
      )
      """
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) {
      // 1.0.7：群聊发送要用的会话 shortId / ticket
      db.execSQL("ALTER TABLE friends ADD COLUMN group_short_id TEXT")
      db.execSQL("ALTER TABLE friends ADD COLUMN group_ticket TEXT")
    }
    if (oldVersion < 3) {
      // 1.0.7：按时段问候代替固定的"早上好"，加上带一言的文案。用户改过 / 删过的不动
      db.execSQL("UPDATE messages SET text = ? WHERE text = ?", arrayOf<Any>("{greeting} ☀️", "早上好 ☀️"))
      val now = System.currentTimeMillis()
      for (text in ADDED_IN_V3) {
        db.rawQuery("SELECT 1 FROM messages WHERE text = ?", arrayOf(text)).use { c ->
          if (!c.moveToFirst()) db.insert("messages", null, ContentValues().apply { put("text", text); put("created_at", now) })
        }
      }
    }
    if (oldVersion < 4) {
      // 1.2.0：记下账号实际登录的抖音 uid，两个本地账号登录同一个抖音号时按 uid 去重；按会话键另存发送日期
      val hasUid = db.rawQuery("PRAGMA table_info(accounts)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.any { it == "douyin_uid" } }
      if (!hasUid) db.execSQL("ALTER TABLE accounts ADD COLUMN douyin_uid TEXT")
      createSentDays(db)
      db.execSQL("INSERT OR REPLACE INTO sent_days (account_id, key, day) SELECT account_id, key, last_sent_day FROM friends WHERE last_sent_day IS NOT NULL")
    }
  }

  private inline fun <T> tx(block: SQLiteDatabase.() -> T): T {
    val db = writableDatabase
    db.beginTransaction()
    try {
      val result = db.block()
      db.setTransactionSuccessful()
      return result
    } finally {
      db.endTransaction()
    }
  }

  private inline fun <T> query(sql: String, vararg args: Any?, map: (Cursor) -> T): List<T> {
    val out = ArrayList<T>()
    readableDatabase.rawQuery(sql, Array(args.size) { args[it]?.toString() }).use { c ->
      while (c.moveToNext()) out.add(map(c))
    }
    return out
  }

  private fun scalar(sql: String, vararg args: Any?): Long =
    readableDatabase.rawQuery(sql, Array(args.size) { args[it]?.toString() }).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

  private fun Cursor.str(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
  private fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))
  private fun Cursor.longOrNull(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
  private fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))
  private fun Cursor.intOrNull(name: String): Int? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getInt(it) }
  private fun Cursor.bool(name: String): Boolean = int(name) != 0

  private inline fun <reified E : Enum<E>> enumOr(value: String?, fallback: E): E =
    enumValues<E>().firstOrNull { it.name == value } ?: fallback

  // ── 账号 ──────────────────────────────────────────────────────────────

  private fun toAccount(c: Cursor) =
    Account(
      id = c.long("id"),
      name = c.str("name") ?: "",
      nickname = c.str("nickname"),
      status = enumOr(c.str("status"), AccountStatus.NEW),
      enabled = c.bool("enabled"),
      lastLoginAt = c.longOrNull("last_login_at"),
      lastSyncAt = c.longOrNull("last_sync_at"),
      createdAt = c.long("created_at"),
      douyinUid = c.str("douyin_uid"),
    )

  fun accounts(): List<Account> = query("SELECT * FROM accounts ORDER BY id", map = ::toAccount)

  fun account(id: Long): Account? = query("SELECT * FROM accounts WHERE id = ?", id, map = ::toAccount).firstOrNull()

  fun accountViews(day: String): List<AccountView> {
    val counts = HashMap<Long, IntArray>()
    readableDatabase
      .rawQuery(
        """
        SELECT account_id,
               COUNT(*) AS total,
               SUM(enabled) AS enabled,
               SUM(CASE WHEN enabled = 1 AND last_sent_day = ?1 THEN 1 ELSE 0 END) AS sent,
               SUM(CASE WHEN enabled = 1 AND last_attempt_day = ?1 AND last_status = 'FAILED' AND COALESCE(last_sent_day, '') != ?1 THEN 1 ELSE 0 END) AS failed
        FROM friends GROUP BY account_id
        """,
        arrayOf(day),
      )
      .use { c -> while (c.moveToNext()) counts[c.getLong(0)] = intArrayOf(c.getInt(1), c.getInt(2), c.getInt(3), c.getInt(4)) }
    return accounts().map { a ->
      val n = counts[a.id] ?: IntArray(4)
      AccountView(a, friendTotal = n[0], friendEnabled = n[1], sentToday = n[2], failedToday = n[3])
    }
  }

  fun createAccount(name: String): Long =
    writableDatabase.insertOrThrow("accounts", null, ContentValues().apply { put("name", name); put("created_at", System.currentTimeMillis()) })

  fun updateAccount(
    id: Long,
    name: String? = null,
    nickname: String? = null,
    status: AccountStatus? = null,
    enabled: Boolean? = null,
    lastLoginAt: Long? = null,
    lastSyncAt: Long? = null,
    douyinUid: String? = null,
  ) {
    val values = ContentValues()
    douyinUid?.let { values.put("douyin_uid", it) }
    name?.let { values.put("name", it) }
    nickname?.let { values.put("nickname", it) }
    status?.let { values.put("status", it.name) }
    enabled?.let { values.put("enabled", if (it) 1 else 0) }
    lastLoginAt?.let { values.put("last_login_at", it) }
    lastSyncAt?.let { values.put("last_sync_at", it) }
    if (values.size() > 0) writableDatabase.update("accounts", values, "id = ?", arrayOf(id.toString()))
  }

  fun deleteAccount(id: Long) {
    writableDatabase.delete("accounts", "id = ?", arrayOf(id.toString()))
  }

  // ── 好友 ──────────────────────────────────────────────────────────────

  private fun toFriend(c: Cursor) =
    Friend(
      id = c.long("id"),
      accountId = c.long("account_id"),
      extId = c.str("ext_id"),
      isGroup = c.bool("is_group"),
      duplicateName = c.bool("dup_name"),
      name = c.str("name") ?: "",
      streakDays = c.intOrNull("streak_days"),
      sparkState = enumOr(c.str("spark_state"), SparkState.UNKNOWN),
      enabled = c.bool("enabled"),
      customMessage = c.str("custom_message"),
      lastSentDay = c.str("last_sent_day"),
      lastStatus = c.str("last_status")?.let { enumOr(it, ItemStatus.FAILED) },
      lastError = c.str("last_error"),
      lastAttemptDay = c.str("last_attempt_day"),
      missing = c.bool("missing"),
      groupShortId = c.str("group_short_id"),
      groupTicket = c.str("group_ticket"),
    )

  fun friends(accountId: Long): List<Friend> =
    query(
      "SELECT * FROM friends WHERE account_id = ? ORDER BY enabled DESC, missing ASC, COALESCE(streak_days, -1) DESC, name COLLATE NOCASE",
      accountId,
      map = ::toFriend,
    )

  /** 同一个抖音号登录的另一个本地账号今天是不是已经给这个会话发过（含未确认） */
  fun sentTodayByTwin(accountId: Long, douyinUid: String, extId: String, day: String): String? =
    query(
      "SELECT a.name FROM friends f JOIN accounts a ON a.id = f.account_id WHERE a.douyin_uid = ? AND a.id != ? AND f.ext_id = ? AND f.last_sent_day = ? LIMIT 1",
      douyinUid,
      accountId,
      extId,
      day,
    ) { it.getString(0) }.firstOrNull()

  fun friend(id: Long): Friend? = query("SELECT * FROM friends WHERE id = ?", id, map = ::toFriend).firstOrNull()

  /** 已托管、今天还没发的好友 */
  fun pendingFriends(accountId: Long, day: String): List<Friend> =
    query(
      "SELECT * FROM friends WHERE account_id = ? AND enabled = 1 AND COALESCE(last_sent_day, '') != ? ORDER BY id",
      accountId,
      day,
      map = ::toFriend,
    )

  fun setFriendEnabled(ids: Collection<Long>, enabled: Boolean) {
    if (ids.isEmpty()) return
    tx {
      val stmt = compileStatement("UPDATE friends SET enabled = ? WHERE id = ?")
      for (id in ids) {
        stmt.bindLong(1, if (enabled) 1 else 0)
        stmt.bindLong(2, id)
        stmt.executeUpdateDelete()
      }
    }
  }

  fun setFriendMessage(id: Long, message: String?) {
    val values = ContentValues()
    val clean = message?.trim().orEmpty()
    if (clean.isEmpty()) values.putNull("custom_message") else values.put("custom_message", clean)
    writableDatabase.update("friends", values, "id = ?", arrayOf(id.toString()))
  }

  fun deleteFriend(id: Long) {
    writableDatabase.delete("friends", "id = ?", arrayOf(id.toString()))
  }

  data class MergeResult(val added: Int, val total: Int)

  /**
   * 把一次同步抓到的会话列表合并进库：新好友插入，已有的更新火花信息，没抓到的标记 missing。
   * [complete] 为 false（列表没滚到底）时不标 missing：没读到不等于不在了。
   */
  fun mergeFriends(accountId: Long, scraped: List<ScrapedFriend>, autoEnableSpark: Boolean, complete: Boolean = true): MergeResult {
    var added = 0
    // 这批里带会话 ID、又同名的：分不清旧的"按昵称存"记录该归谁
    val idNameCount = scraped.filter { it.extId != null }.groupingBy { it.name }.eachCount()
    tx {
      if (complete) execSQL("UPDATE friends SET missing = 1 WHERE account_id = ?", arrayOf<Any>(accountId))
      for (f in scraped) {
        var key = f.extId ?: "name:${f.name}"
        var extId = f.extId
        // 之前只按昵称存下来的记录，这次抓到了会话 ID 就升级成按 ID 绑定。
        // 同名的有好几个时不升级：旧记录的勾选和专属文案不能随扫描顺序落到某一个人头上，旧记录标成重名、暂停发送
        val nameOnly = if (f.extId != null) findFriend(this, accountId, "key = ?", "name:${f.name}") else null
        if (nameOnly != null && (idNameCount[f.name] ?: 0) > 1) execSQL("UPDATE friends SET dup_name = 1 WHERE id = ?", arrayOf<Any>(nameOnly.first))
        var existing = findFriend(this, accountId, "key = ?", key) ?: nameOnly?.takeIf { (idNameCount[f.name] ?: 0) <= 1 }
        if (existing == null && f.extId == null) {
          // 反过来：以前按会话 ID 存的好友，这次页面读不到 ID 了（抖音改版时会这样）。
          // 按昵称认回原来那条并保留它的 ID，否则会多出一条重复的好友，同一个人一天被发两次。
          val sameName = findFriends(this, accountId, "name = ?", f.name)
          if (sameName.size == 1) {
            existing = sameName[0]
            key = existing.second
            extId = existing.third
          } else if (sameName.size > 1) {
            // 库里有几个同名的，页面上又分不出谁是谁：全部标成重名，发送时会跳过
            for (row in sameName) execSQL("UPDATE friends SET dup_name = 1, missing = 0 WHERE id = ?", arrayOf<Any>(row.first))
            continue
          }
        }
        if (existing == null) {
          // 1.0.0 在真实页面上把火花角标和时间也读进了昵称（"小明 669 7分钟前"）。
          // 认回这种旧记录并改成干净的昵称，保住原来的勾选和发送记录，而不是多出一条新的
          val polluted = pollutedNameMatch(this, accountId, f.name)
          if (polluted != null) {
            existing = polluted
            if (f.extId == null) key = "name:${f.name}"
          }
        }
        val values =
          ContentValues().apply {
            put("key", key)
            if (extId == null) putNull("ext_id") else put("ext_id", extId)
            // 读不到会话对象（没有 ID）时也就不知道是不是群，保留库里原来的类型
            if (f.extId != null || existing == null) put("is_group", if (f.isGroup) 1 else 0)
            put("dup_name", if (f.duplicateName) 1 else 0)
            put("name", f.name)
            if (f.streakDays == null) putNull("streak_days") else put("streak_days", f.streakDays)
            put("spark_state", f.sparkState.name)
            put("missing", 0)
            // 这次读不到就保留上次的，不清空
            if (f.groupShortId != null && f.groupTicket != null) {
              put("group_short_id", f.groupShortId)
              put("group_ticket", f.groupTicket)
            }
          }
        if (existing != null) {
          update("friends", values, "id = ?", arrayOf(existing.first.toString()))
        } else {
          values.put("account_id", accountId)
          values.put("enabled", if (autoEnableSpark && !f.isGroup && (f.sparkState == SparkState.LIT || f.sparkState == SparkState.FADING)) 1 else 0)
          // 以前移除过、又同步回来的会话：接上它最近一次的发送日期，当天不会再发一遍
          rawQuery("SELECT day FROM sent_days WHERE account_id = ? AND key = ?", arrayOf(accountId.toString(), key)).use { c ->
            if (c.moveToFirst()) values.put("last_sent_day", c.getString(0))
          }
          insertOrThrow("friends", null, values)
          added++
        }
      }
    }
    return MergeResult(added, scraped.size)
  }

  private fun findFriends(db: SQLiteDatabase, accountId: Long, where: String, arg: String): List<Triple<Long, String, String?>> {
    val out = ArrayList<Triple<Long, String, String?>>()
    db.rawQuery("SELECT id, key, ext_id FROM friends WHERE account_id = ? AND $where", arrayOf(accountId.toString(), arg)).use { c ->
      while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1), if (c.isNull(2)) null else c.getString(2)))
    }
    return out
  }

  /** 只按昵称存下、昵称是 "name + 空格 + 角标/时间" 的旧记录；恰好一条时返回 */
  private fun pollutedNameMatch(db: SQLiteDatabase, accountId: Long, name: String): Triple<Long, String, String?>? {
    val prefix = "$name "
    val out = ArrayList<Triple<Long, String, String?>>()
    db.rawQuery(
      "SELECT id, key, ext_id, name FROM friends WHERE account_id = ? AND ext_id IS NULL AND key LIKE 'name:%'",
      arrayOf(accountId.toString()),
    ).use { c ->
      while (c.moveToNext()) {
        val stored = c.getString(3)
        if (!stored.startsWith(prefix)) continue
        val rest = stored.substring(prefix.length)
        if (NAME_NOISE.containsMatchIn(rest)) out.add(Triple(c.getLong(0), c.getString(1), null))
      }
    }
    return out.singleOrNull()
  }

  private fun findFriend(db: SQLiteDatabase, accountId: Long, where: String, arg: String) = findFriends(db, accountId, where, arg).firstOrNull()

  /**
   * 记下给这个好友发送的结果。未确认也记成当天已处理，避免重复发送。
   * [restoreSentDay] 为 true 时（发送前先记过"未确认"），失败要把 last_sent_day 改回发送前的 [previousSentDay]。
   */
  fun markFriendResult(id: Long, status: ItemStatus, day: String, error: String?, previousSentDay: String? = null, restoreSentDay: Boolean = false) {
    val values =
      ContentValues().apply {
        put("last_status", status.name)
        if (error == null) putNull("last_error") else put("last_error", error)
        put("last_attempt_day", day)
        when {
          status != ItemStatus.FAILED -> put("last_sent_day", day)
          restoreSentDay -> if (previousSentDay == null) putNull("last_sent_day") else put("last_sent_day", previousSentDay)
        }
      }
    tx {
      update("friends", values, "id = ?", arrayOf(id.toString()))
      when {
        status != ItemStatus.FAILED ->
          execSQL("INSERT OR REPLACE INTO sent_days (account_id, key, day) SELECT account_id, key, ? FROM friends WHERE id = ?", arrayOf<Any>(day, id))
        restoreSentDay && previousSentDay != null ->
          execSQL("INSERT OR REPLACE INTO sent_days (account_id, key, day) SELECT account_id, key, ? FROM friends WHERE id = ?", arrayOf<Any>(previousSentDay, id))
        restoreSentDay ->
          execSQL("DELETE FROM sent_days WHERE (account_id, key) IN (SELECT account_id, key FROM friends WHERE id = ?)", arrayOf<Any>(id))
      }
    }
  }

  /** 一条发送结果：明细、整轮计数和好友的当天状态放在同一个事务里写。[friend] 是发送前读到的那份。 */
  fun recordResult(runId: Long, friend: Friend, message: String, status: ItemStatus, error: String?, day: String) {
    tx {
      addRunItem(runId, friend.id, friend.name, message, status, error)
      markFriendResult(friend.id, status, day, error, previousSentDay = friend.lastSentDay, restoreSentDay = true)
    }
  }

  // ── 文案 ──────────────────────────────────────────────────────────────

  private fun toMessage(c: Cursor) = MessageTemplate(c.long("id"), c.str("text") ?: "", c.bool("enabled"))

  fun messages(): List<MessageTemplate> = query("SELECT * FROM messages ORDER BY id", map = ::toMessage)

  fun enabledMessageTexts(): List<String> = query("SELECT text FROM messages WHERE enabled = 1 ORDER BY id") { it.getString(0) }

  fun createMessage(text: String, enabled: Boolean = true, id: Long? = null): Long =
    writableDatabase.insertOrThrow(
      "messages",
      null,
      ContentValues().apply {
        id?.let { put("id", it) }
        put("text", text)
        put("enabled", if (enabled) 1 else 0)
        put("created_at", System.currentTimeMillis())
      },
    )

  fun updateMessage(id: Long, text: String? = null, enabled: Boolean? = null) {
    val values = ContentValues()
    text?.let { values.put("text", it) }
    enabled?.let { values.put("enabled", if (it) 1 else 0) }
    if (values.size() > 0) writableDatabase.update("messages", values, "id = ?", arrayOf(id.toString()))
  }

  fun deleteMessage(id: Long) {
    writableDatabase.delete("messages", "id = ?", arrayOf(id.toString()))
  }

  // ── 发送记录 ──────────────────────────────────────────────────────────

  private fun toRun(c: Cursor) =
    RunRecord(
      id = c.long("id"),
      accountId = c.long("account_id"),
      accountName = c.str("account_name") ?: "",
      day = c.str("day") ?: "",
      status = enumOr(c.str("status"), RunStatus.FAILED),
      startedAt = c.long("started_at"),
      finishedAt = c.longOrNull("finished_at"),
      total = c.int("total"),
      ok = c.int("ok"),
      fail = c.int("fail"),
      uncertain = c.int("uncertain"),
      error = c.str("error"),
    )

  private fun toItem(c: Cursor) =
    RunItem(
      id = c.long("id"),
      runId = c.long("run_id"),
      friendId = c.longOrNull("friend_id"),
      friendName = c.str("friend_name") ?: "",
      message = c.str("message") ?: "",
      status = enumOr(c.str("status"), ItemStatus.FAILED),
      error = c.str("error"),
      at = c.long("at"),
    )

  fun createRun(accountId: Long, day: String, total: Int): Long =
    writableDatabase.insertOrThrow(
      "runs",
      null,
      ContentValues().apply {
        put("account_id", accountId)
        put("day", day)
        put("status", RunStatus.RUNNING.name)
        put("started_at", System.currentTimeMillis())
        put("total", total)
      },
    )

  /** 最近确认发给这个好友的几条消息（新的在前），挑文案时避免重复 */
  fun recentMessagesTo(friendId: Long, limit: Int = 3): List<String> {
    val out = ArrayList<String>()
    readableDatabase.rawQuery(
      "SELECT message FROM run_items WHERE friend_id = ? AND status = ? ORDER BY at DESC, id DESC LIMIT ?",
      arrayOf(friendId.toString(), ItemStatus.SENT.name, limit.toString()),
    ).use { c -> while (c.moveToNext()) out += c.getString(0) }
    return out
  }

  fun addRunItem(runId: Long, friendId: Long?, friendName: String, message: String, status: ItemStatus, error: String?) {
    tx {
      insertOrThrow(
        "run_items",
        null,
        ContentValues().apply {
          put("run_id", runId)
          friendId?.let { put("friend_id", it) }
          put("friend_name", friendName)
          put("message", message)
          put("status", status.name)
          error?.let { put("error", it) }
          put("at", System.currentTimeMillis())
        },
      )
      val column =
        when (status) {
          ItemStatus.SENT -> "ok"
          ItemStatus.FAILED -> "fail"
          ItemStatus.UNCERTAIN -> "uncertain"
        }
      execSQL("UPDATE runs SET $column = $column + 1 WHERE id = ?", arrayOf<Any>(runId))
    }
  }

  fun setRunTotal(runId: Long, total: Int) {
    writableDatabase.execSQL("UPDATE runs SET total = ? WHERE id = ?", arrayOf<Any>(total, runId))
  }

  fun finishRun(runId: Long, status: RunStatus, error: String?) {
    val values =
      ContentValues().apply {
        put("status", status.name)
        if (error == null) putNull("error") else put("error", error)
        put("finished_at", System.currentTimeMillis())
      }
    writableDatabase.update("runs", values, "id = ?", arrayOf(runId.toString()))
  }

  fun run(runId: Long): RunRecord? = query("$RUN_SELECT WHERE r.id = ?", runId, map = ::toRun).firstOrNull()

  fun runs(limit: Int = 200): List<RunRecord> = query("$RUN_SELECT ORDER BY r.id DESC LIMIT $limit", map = ::toRun)

  fun runItems(runId: Long): List<RunItem> = query("SELECT * FROM run_items WHERE run_id = ? ORDER BY id", runId, map = ::toItem)

  /** 进程被杀后残留的"进行中"记录统一收尾；顺便清掉 90 天前的记录。 */
  fun housekeeping() {
    val now = System.currentTimeMillis()
    writableDatabase.execSQL(
      "UPDATE runs SET status = CASE WHEN ok + uncertain > 0 THEN 'PARTIAL' ELSE 'FAILED' END, error = '运行被中断', finished_at = ? WHERE status = 'RUNNING'",
      arrayOf<Any>(now),
    )
    writableDatabase.execSQL("DELETE FROM runs WHERE started_at < ?", arrayOf<Any>(now - 90L * 86_400_000L))
  }

  fun messageCount(): Long = scalar("SELECT COUNT(*) FROM messages")

  companion object {
    const val DB_VERSION = 4
    /** 1.0.7 新增的文案，升级时补进老用户的文案库 */
    val ADDED_IN_V3 = listOf("{greeting}，{hitokoto}", "第 {days} 天的火花｜{hitokoto}", "{now:M月d日} {weekday}，{hitokoto}")
    val DEFAULT_MESSAGES = listOf("🔥", "续火花~", "今日份火花 {date}", "{greeting} ☀️", "打卡 🔥 第 {days} 天") + ADDED_IN_V3
    private const val RUN_SELECT = "SELECT r.*, a.name AS account_name FROM runs r JOIN accounts a ON a.id = r.account_id"
  }
}

/**
 * 旧版误读进昵称里的东西。每一行结尾都有最后一条消息的时间，所以必须带时间或"消失 / 重燃"这类角标才算；
 * 只多一个数字（"Tom 2"）不算。
 */
private val NAME_NOISE = Regex("""\d+\s*(秒|分钟|小时|天|周|个月)前|刚刚|昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|\d{1,2}:\d{2}|\d{1,2}/\d{1,2}|消失|熄灭|重燃""")

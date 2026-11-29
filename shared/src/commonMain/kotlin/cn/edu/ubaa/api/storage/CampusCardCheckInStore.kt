package cn.edu.ubaa.api.storage

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 一条刷卡签到记录。 */
@Serializable
data class CardCheckInRecord(
    /** 卡序列号，如 `EE 9D 98 7D`。 */
    val uid: String,
    /** 签到时间（epoch 毫秒）。 */
    val atEpochMs: Long,
    /** 打卡点名称（用户自定义，如「实验室」「图书馆」），可空。 */
    val label: String? = null,
)

/**
 * 刷卡签到记录的本地存储。
 *
 * 只保存卡号与时间，不保存任何卡内数据；也不与学校系统交互（签到动机是「自己记录到岗」，不是伪造凭证）。
 */
object CampusCardCheckInStore {
  private const val KEY_RECORDS = "campus_card_checkins"
  private const val MAX_RECORDS = 500

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  private var _settings: Settings? = null
  var settings: Settings
    get() = _settings ?: Settings().also { _settings = it }
    set(value) {
      _settings = value
    }

  /** 全部记录，按时间倒序（最新在前）。 */
  fun all(): List<CardCheckInRecord> {
    val raw = settings.getStringOrNull(KEY_RECORDS) ?: return emptyList()
    return runCatching { json.decodeFromString<List<CardCheckInRecord>>(raw) }
        .getOrDefault(emptyList())
        .sortedByDescending { it.atEpochMs }
  }

  /** 最近一次签到记录。 */
  fun latest(): CardCheckInRecord? = all().firstOrNull()

  /** 某张卡的全部记录（时间倒序）。 */
  fun forCard(uid: String): List<CardCheckInRecord> = all().filter { it.uid == uid }

  /** 追加一条记录；超出上限时丢弃最旧的。 */
  fun add(record: CardCheckInRecord): List<CardCheckInRecord> {
    val merged = (listOf(record) + all()).sortedByDescending { it.atEpochMs }.take(MAX_RECORDS)
    settings.putString(KEY_RECORDS, json.encodeToString(merged))
    return merged
  }

  fun clear() {
    settings.remove(KEY_RECORDS)
  }
}

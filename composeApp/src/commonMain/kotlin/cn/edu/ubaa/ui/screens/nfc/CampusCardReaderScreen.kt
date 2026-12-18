package cn.edu.ubaa.ui.screens.nfc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.api.storage.CampusCardCheckInStore
import cn.edu.ubaa.api.storage.CardCheckInRecord
import cn.edu.ubaa.nfc.CampusCardSnapshot
import cn.edu.ubaa.nfc.NfcStatus
import cn.edu.ubaa.nfc.rememberCampusCardReader
import cn.edu.ubaa.ui.common.components.InfoRow
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.NoticeKind
import cn.edu.ubaa.ui.common.components.PageSection
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 校园卡 NFC 读取器 + 刷卡签到。
 *
 * 读卡只读不写：卡序列号、技术类型、MIFARE 扇区可见性、ISO-DEP 的公开应用。 签到是本地记录（卡号 + 时间 + 打卡点），不与学校系统交互——用途是「自己记到岗」，
 * 不涉及任何支付，也不伪造凭证。
 */
@OptIn(ExperimentalTime::class)
@Composable
fun CampusCardReaderScreen(modifier: Modifier = Modifier) {
  var status by remember { mutableStateOf<NfcStatus>(NfcStatus.Waiting) }
  val reader = rememberCampusCardReader { status = it }
  val clipboard = LocalClipboardManager.current
  // 记录「已复制」对应的卡号：换卡/重读后自动恢复成「复制卡号」，不会沿用上一张卡的提示。
  var copiedUid by remember { mutableStateOf<String?>(null) }

  var checkIns by remember { mutableStateOf(CampusCardCheckInStore.all()) }
  var checkInLabel by remember { mutableStateOf("") }
  var lastCheckInMessage by remember { mutableStateOf<String?>(null) }

  val today = remember(checkIns) { todayPrefix() }
  val todayCount =
      remember(checkIns, today) { checkIns.count { formatDate(it.atEpochMs).startsWith(today) } }
  val snapshot = (status as? NfcStatus.Success)?.snapshot

  // 读卡结果变化（换卡 / 重读 / 回到等待）时清掉上一张卡的临时提示，避免张冠李戴。
  LaunchedEffect(snapshot?.uid) {
    copiedUid = null
    lastCheckInMessage = null
  }

  LazyColumn(
      modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item { Spacer(Modifier.height(8.dp)) }

    item {
      PageSection(title = "读卡", subtitle = "把卡片贴在手机背面上半部分，保持 1~2 秒") {
        when (val s = status) {
          NfcStatus.Unsupported ->
              InlineNotice(
                  kind = NoticeKind.Warning,
                  text = "当前平台不支持读卡。iOS 只开放 NDEF 读取，桌面端没有 NFC 硬件——请用 Android 手机。",
              )
          NfcStatus.Disabled ->
              InlineNotice(
                  kind = NoticeKind.Warning,
                  text = "系统 NFC 已关闭。请在「设置 → 更多连接 → NFC」里打开后返回本页。",
              )
          NfcStatus.Waiting -> Text("等待贴卡…", style = MaterialTheme.typography.bodyMedium)
          NfcStatus.Reading -> Text("正在读取…", style = MaterialTheme.typography.bodyMedium)
          is NfcStatus.Failed ->
              InlineNotice(
                  kind = NoticeKind.Error,
                  text = s.message,
                  actionLabel = "重试",
                  onAction = { status = NfcStatus.Waiting },
              )
          is NfcStatus.Success -> {
            InlineNotice(kind = NoticeKind.Success, text = "读取成功：${s.snapshot.uid}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                  onClick = {
                    clipboard.setText(AnnotatedString(s.snapshot.uid))
                    copiedUid = s.snapshot.uid
                  }
              ) {
                Text(if (copiedUid == s.snapshot.uid) "卡号已复制" else "复制卡号")
              }
              OutlinedButton(onClick = { status = NfcStatus.Waiting }) { Text("重读") }
            }
          }
        }
        if (!reader.isSupported) {
          Text(
              text = "提示：读卡依赖手机 NFC 硬件，模拟器与桌面端不可用。",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    // 签到区：读出卡号后即可打卡
    item {
      PageSection(
          title = "刷卡签到",
          subtitle = "读出卡号后点「签到」，记录本次时间与打卡点（仅存本机）",
      ) {
        if (snapshot == null) {
          Text(
              text = "先贴卡读取，读成功后这里会出现签到按钮。",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          InfoRow(label = "卡号", value = snapshot.uid)
          OutlinedTextField(
              value = checkInLabel,
              onValueChange = { checkInLabel = it },
              label = { Text("打卡点（可选），如 实验室 / 图书馆") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
          )
          Button(
              onClick = {
                val record =
                    CardCheckInRecord(
                        uid = snapshot.uid,
                        atEpochMs = Clock.System.now().toEpochMilliseconds(),
                        label = checkInLabel.trim().ifBlank { null },
                    )
                checkIns = CampusCardCheckInStore.add(record)
                lastCheckInMessage = "签到成功：${formatDateTime(record.atEpochMs)}"
              },
              modifier = Modifier.fillMaxWidth(),
          ) {
            Text("签到")
          }
        }
        lastCheckInMessage?.let { msg -> InlineNotice(kind = NoticeKind.Success, text = msg) }
        InfoRow(label = "今日签到", value = "${todayCount} 次")
        checkIns.firstOrNull()?.let {
          InfoRow(label = "最近一次", value = formatDateTime(it.atEpochMs))
        }
      }
    }

    if (snapshot != null) {
      item { CardIdentitySection(snapshot) }
      item { MifareSection(snapshot) }
      item { CpuSection(snapshot) }
      item { InterpretSection(snapshot) }
    }

    if (checkIns.isNotEmpty()) {
      item {
        CheckInHistorySection(checkIns) {
          checkIns = emptyList()
          lastCheckInMessage = null
          CampusCardCheckInStore.clear()
        }
      }
    }

    item { Spacer(Modifier.height(16.dp)) }
  }
}

@Composable
private fun CheckInHistorySection(records: List<CardCheckInRecord>, onClear: () -> Unit) {
  val shown = records.take(10)
  PageSection(
      title = "签到记录",
      subtitle =
          if (records.size > shown.size) "本机共 ${records.size} 条，显示最近 ${shown.size} 条"
          else "本机共 ${records.size} 条",
  ) {
    shown.forEach { record ->
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
          Text(
              text = formatDateTime(record.atEpochMs),
              style = MaterialTheme.typography.bodyMedium,
          )
          val sub = listOfNotNull(record.label, record.uid).joinToString(" · ")
          Text(
              text = sub,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    TextButton(onClick = onClear) { Text("清空记录") }
  }
}

@Composable
private fun CardIdentitySection(snapshot: CampusCardSnapshot) {
  PageSection(title = "卡片身份") {
    InfoRow(label = "卡号", value = snapshot.uid, emphasize = true)
    snapshot.cardType?.let { InfoRow(label = "卡型", value = it) }
    snapshot.sak?.let { InfoRow(label = "SAK", value = it) }
    snapshot.atqa?.let { InfoRow(label = "ATQA", value = it) }
    InfoRow(label = "技术", value = snapshot.techList.joinToString("、").ifBlank { "未知" })
    snapshot.ats?.let {
      InfoRow(label = "ATS", value = it)
      Text(
          text = "ATS 存在说明这张卡支持 ISO-DEP（APDU 交换），是双协议卡的关键特征。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun MifareSection(snapshot: CampusCardSnapshot) {
  val mifare = snapshot.mifare ?: return
  PageSection(title = "MIFARE 部分", subtitle = "用出厂默认密钥尝试读取，仅统计可读性") {
    InfoRow(label = "扇区数", value = mifare.sectorCount.toString())
    InfoRow(label = "可读扇区", value = "${mifare.readableSectors} / ${mifare.sectorCount}")
    InfoRow(label = "含数据", value = if (mifare.hasNonZeroData) "是" else "否（仅承载卡号）")
    if (mifare.blockPreview.isNotEmpty()) {
      Text(
          text = "块预览",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      mifare.blockPreview.forEach { line ->
        Text(
            text = line,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
}

@Composable
private fun CpuSection(snapshot: CampusCardSnapshot) {
  PageSection(title = "CPU / ISO-DEP 部分", subtitle = "只探测公开应用，不涉及密钥与受保护数据") {
    if (snapshot.applications.isEmpty()) {
      Text(
          text =
              if (snapshot.techList.contains("IsoDep")) {
                "卡片支持 ISO-DEP，但未探测到已知公开应用（可能只响应私有 AID）。"
              } else {
                "这张卡没有 ISO-DEP 技术，属于纯 MIFARE 卡。"
              },
          style = MaterialTheme.typography.bodyMedium,
      )
    } else {
      snapshot.applications.forEach { app ->
        Column {
          Text(
              app.name,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
          )
          app.aid?.let {
            Text(
                text = "AID $it",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun InterpretSection(snapshot: CampusCardSnapshot) {
  PageSection(title = "解读") {
    if (snapshot.isDualProtocol) {
      Text(
          text =
              "这张卡是「M1 + CPU」双协议卡：MIFARE 部分只提供卡号（门禁、考勤这类" + "「报个号比白名单」的场景用它），金额与身份认证走 CPU 芯片的加密交易。",
          style = MaterialTheme.typography.bodyMedium,
      )
      Spacer(Modifier.height(4.dp))
      Text(
          text = "所以手机钱包「模拟门禁卡」只能复制到 M1 这一半——签到/开门可以，吃饭不行，而且和实体卡互不影响。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Text(
          text = "未检测到 ISO-DEP 技术，这张卡只有 MIFARE 部分。",
          style = MaterialTheme.typography.bodyMedium,
      )
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = "本页只读：不写卡、不模拟卡、不做密钥恢复。签到记录只存在本机，不上传任何服务器。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

private fun formatDate(epochMs: Long): String = formatDateTime(epochMs).substringBefore(' ')

private fun formatDateTime(epochMs: Long): String {
  val local: LocalDateTime =
      kotlin.time.Instant.fromEpochMilliseconds(epochMs)
          .toLocalDateTime(TimeZone.currentSystemDefault())
  fun pad(v: Int) = v.toString().padStart(2, '0')
  return "${local.year}-${pad(local.monthNumber)}-${pad(local.dayOfMonth)} " +
      "${pad(local.hour)}:${pad(local.minute)}"
}

private fun todayPrefix(): String {
  val local = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
  fun pad(v: Int) = v.toString().padStart(2, '0')
  return "${local.year}-${pad(local.monthNumber)}-${pad(local.dayOfMonth)}"
}

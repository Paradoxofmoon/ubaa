package cn.edu.ubaa.ui.screens.sport

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.ubaa.api.local.CgyyCaptchaImageData
import cn.edu.ubaa.api.local.decodeCgyyCaptchaImage
import cn.edu.ubaa.model.dto.CgyyClickWordCaptchaDto
import cn.edu.ubaa.model.dto.CgyyOrderPayResult
import cn.edu.ubaa.ui.common.util.BackHandlerCompat
import cn.edu.ubaa.ui.screens.cgyy.CgyySportCaptchaPoint

@Composable
internal fun SportPayDialog(
    pay: CgyyOrderPayResult,
    payError: String?,
    isPaying: Boolean,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text("订单支付") },
      text = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          pay.payFee?.let {
            Text("应付金额：¥${formatFee(it)}", style = MaterialTheme.typography.titleMedium)
          }
          val payCode = pay.payCode
          if (payCode != null) {
            val image =
                remember(payCode) {
                  runCatching { decodeCgyyCaptchaImage("data:image/png;base64,$payCode") }
                      .getOrNull()
                }
            if (image != null) {
              Box(
                  modifier =
                      Modifier.size(240.dp)
                          .clip(RoundedCornerShape(8.dp))
                          .background(MaterialTheme.colorScheme.surfaceVariant),
                  contentAlignment = Alignment.Center,
              ) {
                Image(
                    bitmap = remember(image) { cgyyCaptchaImageBitmap(image) },
                    contentDescription = "支付二维码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
              }
            } else {
              Text("二维码解码失败", color = MaterialTheme.colorScheme.error)
            }
          }
          Text(
              "请使用航财通·校园付扫码支付",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          pay.scanTip
              ?.takeIf { it.isNotBlank() }
              ?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
          payError?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
          }
          if (isPaying) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          }
        }
      },
      confirmButton = { TextButton(onClick = onDismiss) { Text("已完成支付") } },
      dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
  )
}

@Composable
internal fun SportPayChannelDialog(
    onChooseWx: () -> Unit,
    onChooseAli: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text("选择支付方式") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
              "订单已提交，请选择支付渠道：",
              style = MaterialTheme.typography.bodyMedium,
          )
          OutlinedButton(
              onClick = onChooseWx,
              modifier = Modifier.fillMaxWidth().height(48.dp),
          ) {
            Text("微信支付")
          }
          OutlinedButton(
              onClick = onChooseAli,
              modifier = Modifier.fillMaxWidth().height(48.dp),
          ) {
            Text("支付宝支付")
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = onDismiss) { Text("稍后支付") } },
  )
}

@Composable
internal fun SportSubmitBar(
    phone: String,
    onPhoneChange: (String) -> Unit,
    totalFee: Double?,
    selectedCount: Int,
    isSubmitting: Boolean,
    onSubmit: (Int, Int) -> Unit,
) {
  var buttonPosition by remember { mutableStateOf<LayoutCoordinates?>(null) }
  Surface(modifier = Modifier.fillMaxWidth(), shadowElevation = 8.dp) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedTextField(
          value = phone,
          onValueChange = onPhoneChange,
          label = { Text("手机号") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
          modifier = Modifier.fillMaxWidth(),
      )
      Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
            if (totalFee != null) "订单金额：¥${formatFee(totalFee)}" else "请选择时段",
            style = MaterialTheme.typography.bodyMedium,
            color =
                if (totalFee != null) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "已选 $selectedCount 个时段",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Button(
          onClick = {
            val coords = buttonPosition
            val clientX =
                if (coords != null) {
                  (coords.positionInRoot().x + coords.size.width / 2f).toInt()
                } else {
                  0
                }
            val clientY =
                if (coords != null) {
                  (coords.positionInRoot().y + coords.size.height / 2f).toInt()
                } else {
                  0
                }
            onSubmit(clientX, clientY)
          },
          enabled = selectedCount > 0 && phone.isNotBlank() && !isSubmitting,
          modifier =
              Modifier.fillMaxWidth().height(48.dp).onGloballyPositioned { buttonPosition = it },
      ) {
        if (isSubmitting) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("提交预约")
        }
      }
    }
  }
}

@Composable
internal fun SportClickWordCaptchaOverlay(
    captcha: CgyyClickWordCaptchaDto,
    image: CgyyCaptchaImageData,
    points: List<CgyySportCaptchaPoint>,
    isLoading: Boolean,
    error: String?,
    onTap: (Int, Int, Int, Int) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
  Box(
      modifier = Modifier.fillMaxSize().background(Color(0x99000000)).clickable(enabled = false) {},
      contentAlignment = Alignment.Center,
  ) {
    Card(modifier = Modifier.fillMaxWidth().padding(24.dp)) {
      Column(
          modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
            "请按顺序点击：${captcha.wordList.joinToString("、")}",
            style = MaterialTheme.typography.titleSmall,
        )
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = 320.dp)
                    .aspectRatio(image.width.toFloat() / maxOf(1, image.height))
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .pointerInput(image) {
                      detectTapGestures { offset ->
                        onTap(offset.x.toInt(), offset.y.toInt(), size.width, size.height)
                      }
                    },
        ) {
          Image(
              bitmap = remember(image) { cgyyCaptchaImageBitmap(image) },
              contentDescription = "点选验证码",
              contentScale = ContentScale.Fit,
              modifier = Modifier.fillMaxSize(),
          )
          points.forEachIndexed { index, p ->
            Box(
                modifier =
                    Modifier.offset { IntOffset(p.x - 12, p.y - 12) }
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(enabled = false) {},
                contentAlignment = Alignment.Center,
            ) {
              Text(
                  "${index + 1}",
                  color = MaterialTheme.colorScheme.onPrimary,
                  fontSize = 12.sp,
              )
            }
          }
        }
        error?.let {
          Text(
              it,
              color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.bodySmall,
          )
        }
        if (isLoading) {
          Box(
              modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
              contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          TextButton(onClick = onDismiss) { Text("取消") }
          TextButton(onClick = onRefresh) { Text("刷新") }
        }
      }
    }
  }
  BackHandlerCompat { onDismiss() }
}

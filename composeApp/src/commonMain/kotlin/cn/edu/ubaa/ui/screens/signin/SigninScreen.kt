package cn.edu.ubaa.ui.screens.signin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.SigninClassDto
import cn.edu.ubaa.ui.icons.LocalAppIcons

/** 课堂签到主界面。 展示今日课程列表并提供一键签到按钮。 */
@Composable
fun SigninScreen(viewModel: SigninViewModel) {
  val uiState by viewModel.uiState.collectAsState()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(uiState.signinResult) {
    uiState.signinResult?.let {
      snackbarHostState.showSnackbar(it)
      viewModel.clearSigninResult()
    }
  }

  Scaffold(
      contentWindowInsets =
          WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
      snackbarHost = { SnackbarHost(snackbarHostState) },
      floatingActionButton = {
        FloatingActionButton(onClick = { viewModel.loadTodayClasses() }) {
          Icon(LocalAppIcons.current.Refresh, "刷新")
        }
      },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
      when {
        uiState.classes.isLoading ->
            Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        uiState.classes.data.isNullOrEmpty() && uiState.classes.error != null ->
            Box(Modifier.fillMaxSize(), Alignment.Center) {
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = uiState.classes.error.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = { viewModel.loadTodayClasses() }) { Text("重试") }
              }
            }
        uiState.classes.data.isNullOrEmpty() ->
            Box(Modifier.fillMaxSize(), Alignment.Center) { Text("今日无课程安排") }
        else -> {
          // 已有课程列表时刷新失败：保留列表并在顶部提示错误，而不是整页替换成错误文案
          uiState.classes.error?.let { message ->
            SigninErrorNotice(message = message, onRetry = { viewModel.loadTodayClasses() })
            Spacer(Modifier.height(12.dp))
          }
          LazyColumn(
              verticalArrangement = Arrangement.spacedBy(16.dp),
              modifier = Modifier.fillMaxSize(),
          ) {
            items(uiState.classes.data.orEmpty()) { clazz ->
              SigninClassCard(
                  clazz = clazz,
                  onSigninClick = { viewModel.performSignin(clazz.courseId) },
                  isSigningIn = uiState.signingInCourseId == clazz.courseId,
                  signInEnabled = uiState.signingInCourseId == null,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SigninErrorNotice(message: String, onRetry: () -> Unit) {
  Surface(
      modifier = Modifier.fillMaxWidth(),
      color = MaterialTheme.colorScheme.errorContainer,
      contentColor = MaterialTheme.colorScheme.onErrorContainer,
      shape = RoundedCornerShape(12.dp),
  ) {
    Row(
        modifier =
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text = message,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onRetry) { Text("重试") }
    }
  }
}

/**
 * 单个签到课程卡片。
 *
 * @param signInEnabled 是否允许发起签到；ViewModel 只有一个 signingInCourseId，同一时间只允许一个签到请求在途，
 *   其它课程按钮在此期间保持禁用，避免并发签到互相覆盖状态。
 */
@Composable
fun SigninClassCard(
    clazz: SigninClassDto,
    onSigninClick: () -> Unit,
    isSigningIn: Boolean,
    signInEnabled: Boolean = true,
) {
  val isSigned = clazz.signStatus == 1
  Card(
      modifier = Modifier.fillMaxWidth(),
      colors =
          CardDefaults.cardColors(
              containerColor =
                  if (isSigned) MaterialTheme.colorScheme.primaryContainer
                  else MaterialTheme.colorScheme.surfaceVariant
          ),
      elevation = CardDefaults.cardElevation(2.dp),
  ) {
    Row(
        modifier = Modifier.padding(20.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
            text = clazz.courseName,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
              LocalAppIcons.current.AccessTime,
              null,
              Modifier.size(14.dp),
              MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
              text = "${clazz.classBeginTime} - ${clazz.classEndTime}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (isSigned)
          Icon(
              LocalAppIcons.current.CheckCircle,
              "已签到",
              Modifier.size(32.dp),
              MaterialTheme.colorScheme.primary,
          )
      else
          Button(onClick = onSigninClick, enabled = signInEnabled && !isSigningIn) {
            if (isSigningIn)
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            else Text("签到")
          }
    }
  }
}

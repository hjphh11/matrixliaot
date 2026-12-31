package ink.qingwu.changting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.MatrixDiscovery
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(onLoggedIn: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val progress by repo.loginProgress.collectAsStateWithLifecycle()

    var server by rememberSaveable { mutableStateOf("matrix.qingwu.ink") }
    var user by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus: FocusManager = LocalFocusManager.current

    val submit: () -> Unit = {
        if (!loading) {
            if (user.isBlank()) {
                error = "请输入用户名"
            } else if (password.isEmpty()) {
                error = "请输入密码"
            } else {
                focus.clearFocus()
                error = null
                loading = true
                scope.launch {
                    val res = repo.login(server, user, password)
                    loading = false
                    res.onSuccess { onLoggedIn() }.onFailure { error = it.message ?: "登录失败" }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.White).imePadding()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp)
        ) {
            Spacer(Modifier.statusBarsPadding().height(52.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(WeColors.Green),
                    contentAlignment = Alignment.Center
                ) {
                    Text("亭", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))
                Text("长亭", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = WeColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("连接 Matrix 的聊天", fontSize = 13.sp, color = WeColors.TextSecondary)
            }
            Spacer(Modifier.height(36.dp))

            // 服务器
            FieldRow("服务器") {
                BasicTextField(
                    value = server,
                    onValueChange = { server = it; error = null },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, color = WeColors.TextPrimary),
                    cursorBrush = SolidColor(WeColors.Green),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (server.isEmpty()) Text("例如 matrix.qingwu.ink", color = WeColors.TextHint, fontSize = 16.sp)
                            inner()
                        }
                    }
                )
            }
            WeDivider()
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                ServerChip("长亭", "matrix.qingwu.ink", selected = server == "matrix.qingwu.ink") { server = it; error = null }
                ServerChip("matrix.org", "matrix.org", selected = server == "matrix.org") { server = it; error = null }
                Text("也可以填任何自建服务器或 :8448 地址", fontSize = 11.sp, color = WeColors.TextHint, modifier = Modifier.align(Alignment.CenterVertically))
            }

            // 用户名
            FieldRow("用户名") {
                BasicTextField(
                    value = user,
                    onValueChange = { user = it; error = null },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, color = WeColors.TextPrimary),
                    cursorBrush = SolidColor(WeColors.Green),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (user.isEmpty()) Text("用户名 或 @用户名:服务器", color = WeColors.TextHint, fontSize = 16.sp)
                            inner()
                        }
                    }
                )
            }
            if (MatrixDiscovery.looksLikeUserId(user)) {
                Text(
                    "完整 Matrix ID：服务器自动取「:」后的域名（${user.substringAfterLast(":")}）",
                    fontSize = 11.sp, color = WeColors.Link, modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            WeDivider()

            // 密码
            FieldRow("密码") {
                BasicTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, color = WeColors.TextPrimary),
                    cursorBrush = SolidColor(WeColors.Green),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (password.isEmpty()) Text("密码", color = WeColors.TextHint, fontSize = 16.sp)
                            inner()
                        }
                    }
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(36.dp).clickable { showPassword = !showPassword },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (showPassword) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                        tint = WeColors.TextHint,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            WeDivider()

            Spacer(Modifier.height(26.dp))

            // 登录按钮
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (loading) WeColors.Green.copy(alpha = 0.65f) else WeColors.Green)
                    .clickable(enabled = !loading, onClick = submit),
                contentAlignment = Alignment.Center
            ) {
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(progress.ifBlank { "请稍候…" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                } else {
                    Text("登录", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }

            if (error != null) {
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(WeColors.ErrorBg).padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text(error ?: "", color = WeColors.ErrorText, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            if (!loading && progress.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(progress, color = WeColors.Link, fontSize = 12.sp, lineHeight = 17.sp)
            }

            Spacer(Modifier.height(22.dp))
            Text(
                "底层使用 Matrix 协议：登录时自动通过 .well-known 发现服务器、读取 /_matrix/client/versions 协商 API 版本与媒体接口，并兼容旧版服务器。",
                fontSize = 11.sp, color = WeColors.TextHint, lineHeight = 16.sp
            )
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}

@Composable
private fun FieldRow(label: String, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(54.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = {
            Text(label, fontSize = 15.sp, color = WeColors.TextPrimary, modifier = Modifier.width(64.dp))
            content()
        }
    )
}

@Composable
private fun ServerChip(label: String, value: String, selected: Boolean, onClick: (String) -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFFE6F7EE) else Color(0xFFF2F3F5))
            .clickable { onClick(value) }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(label, fontSize = 12.sp, color = if (selected) WeColors.Green else WeColors.TextSecondary)
    }
}

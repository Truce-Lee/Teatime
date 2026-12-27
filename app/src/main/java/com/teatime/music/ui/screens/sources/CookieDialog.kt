package com.teatime.music.ui.screens.sources

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.teatime.music.source.MusicSource
import com.teatime.music.source.engine.CookieGrant

@Composable
internal fun CookieDialog(
    source: MusicSource,
    hasExisting: Boolean,
    onSave: (MusicSource, CookieGrant?) -> Unit,
    onDismiss: () -> Unit,
) {
    var domain by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("授权「${source.displayName}」") },
        text = {
            Column {
                Text("Cookie 保存在本机，仅随指定主机的 HTTPS 请求发送。插件可以读取响应内容，只授权给可信插件。更新插件后需重新授权。")
                OutlinedTextField(domain, { domain = it }, singleLine = true, label = { Text("主机名，如 api.example.org") })
                OutlinedTextField(value, { value = it }, singleLine = true, label = { Text("Cookie：key=value") },
                    visualTransformation = PasswordVisualTransformation())
                if (invalid) Text("请检查主机名和 Cookie 格式", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val grant = runCatching { CookieGrant.create(domain, value) }.getOrNull()
                if (grant == null) invalid = true else {
                    onSave(source, grant)
                    onDismiss()
                }
            }) { Text("保存授权") }
        },
        dismissButton = {
            Row {
                if (hasExisting) TextButton(onClick = { onSave(source, null); onDismiss() }) { Text("清除") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

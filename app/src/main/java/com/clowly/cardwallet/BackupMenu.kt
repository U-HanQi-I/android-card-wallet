package com.clowly.cardwallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
internal fun BackupMenu(wallet: WalletViewModel) {
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) {
        wallet.finishTransfer(it, false)
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { wallet.finishTransfer(it, true) }
    var expanded by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<Boolean?>(null) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = !wallet.busy) { Text("备份与恢复") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("加密备份") }, enabled = wallet.cards.isNotEmpty(),
                onClick = { expanded = false; restoring = false },
            )
            DropdownMenuItem(
                text = { Text("从备份恢复") },
                onClick = { expanded = false; restoring = true },
            )
        }
    }
    wallet.transfer?.let { status ->
        AlertDialog(
            onDismissRequest = {}, confirmButton = {},
            title = { Text(status) }, text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        )
    }
    restoring?.let { restore ->
        var password by remember { mutableStateOf("") }
        var confirmation by remember { mutableStateOf("") }
        val mismatch = !restore && confirmation.isNotEmpty() && confirmation != password
        AlertDialog(
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            onDismissRequest = { restoring = null },
            title = { Text(if (restore) "从备份恢复" else "加密备份") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (restore) "输入备份密码，然后选择 .cwb 文件。新卡按备份顺序追加，已有卡片保留本机内容。"
                        else "将导出全部 ${wallet.cards.size} 张卡片，包含卡面、卡号、CVV 和备注。请妥善保管密码，遗忘后无法找回。")
                    PasswordField("备份密码", password) { password = it }
                    if (!restore) {
                        PasswordField("再次输入密码", confirmation) { confirmation = it }
                        Text(if (mismatch) "两次密码不一致" else "至少 8 位，建议使用较长的独立密码。",
                            color = if (mismatch) MaterialTheme.colorScheme.error else Quiet)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { restoring = null }) { Text("取消") } },
            confirmButton = {
                TextButton(
                    enabled = password.length >= 8 && password.isNotBlank() && (restore || password == confirmation),
                    onClick = {
                        wallet.prepareTransfer(password.toCharArray())
                        restoring = null
                        if (restore) open.launch(arrayOf("*/*")) else {
                            val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                            create.launch("CardWallet-$time.cwb")
                        }
                    },
                ) { Text(if (restore) "选择文件并恢复" else "选择保存位置") }
            },
        )
    }
}

@Composable
private fun PasswordField(title: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = change, label = { Text(title) },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
    )
}

package io.github.mayak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mayak.core.Seal
import io.github.mayak.tr

/** A six-figure passcode, shown to the owner as three pairs so it is easy to read out. */
fun showCode(code: String): String = code.chunked(2).joinToString(" ")

/** Asks for the owner's passcode and checks it against the stored verifier. [why] names what is being turned off. */
@Composable
fun AskCode(verifier: String, why: String, feel: io.github.mayak.phone.Feel, onClose: () -> Unit, onOk: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val s = MaterialTheme.colorScheme
    AlertDialog(
        onClose,
        title = { Text(tr("Пароль владельца", "Owner passcode")) },
        text = {
            Column {
                Text(why, style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (wrong) s.errorContainer else s.surfaceContainerHighest).padding(vertical = 14.dp), Alignment.Center) {
                    Text(code.padEnd(6, '•').chunked(1).joinToString("  "), style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp), color = if (wrong) s.onErrorContainer else s.onSurface)
                }
                Spacer(Modifier.height(12.dp))
                for (row in listOf("123", "456", "789", "⌫0 ")) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (ch in row) when (ch) {
                        ' ' -> Spacer(Modifier.weight(1f))
                        '⌫' -> Key("⌫", Modifier.weight(1f)) { feel.tick(); wrong = false; code = code.dropLast(1) }
                        else -> Key(ch.toString(), Modifier.weight(1f)) {
                            feel.tap(); wrong = false
                            if (code.length < 6) code += ch
                            if (code.length == 6) {
                                if (Seal.checkLock(verifier, code)) { feel.lock(); onOk() } else { feel.fail(); wrong = true; code = "" }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClose) { Text(tr("Отмена", "Cancel")) } },
    )
}

@Composable
private fun Key(label: String, modifier: Modifier, onClick: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Box(modifier.press(label, sink = 0.9f, onClick = onClick).height(52.dp).clip(RoundedCornerShape(16.dp)).background(s.secondaryContainer), Alignment.Center) {
        Text(label, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), color = s.onSecondaryContainer)
    }
}

/** Shows a freshly made passcode once, for the owner to write down. */
@Composable
fun NewCode(code: String, onClose: () -> Unit) {
    val s = MaterialTheme.colorScheme
    AlertDialog(
        onClose,
        title = { Text(tr("Запиши пароль", "Write the passcode down")) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(s.primaryContainer).padding(vertical = 22.dp), Alignment.Center) {
                    Text(showCode(code), style = MaterialTheme.typography.displaySmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 4.sp), color = s.onPrimaryContainer)
                }
                Spacer(Modifier.height(16.dp))
                Text(tr("Он есть только у тебя и защищает все твои телефоны. Без него нельзя выключить защиту или трекинг. Покажется один раз.", "Only you have it and it protects all your phones. Without it, protection and tracking cannot be turned off. Shown once."), style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        },
        confirmButton = { TextButton(onClose) { Text(tr("Записал", "Got it")) } },
    )
}

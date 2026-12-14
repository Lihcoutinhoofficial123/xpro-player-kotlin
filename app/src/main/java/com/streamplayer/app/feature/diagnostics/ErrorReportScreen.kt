package com.streamplayer.app.feature.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamplayer.app.designsystem.V41Button
import com.streamplayer.app.designsystem.XProBorder
import kotlinx.coroutines.launch

private enum class SendState { IDLE, SENDING, SENT, FAILED }

/**
 * Balão discreto de log (v2.10, ideia do Willian): erro NÃO vira tela de
 * erro pro cliente. O app abre normal e um balãozinho embaixo oferece
 * "Enviar log para o fornecedor?" — envio direto pro coletor, com
 * confirmação; ou limpar e continuar. Nada técnico na tela.
 */
@Composable
fun LogBalloon(
    report: String,
    onClearAndContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var state by remember { mutableStateOf(SendState.IDLE) }
    val scope = rememberCoroutineScope()
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xF214141C))
            .border(1.dp, XProBorder, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Algo não abriu da última vez.",
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            when (state) {
                SendState.SENT -> "Log enviado. Obrigado — já ajuda a corrigir."
                SendState.FAILED -> "Não deu pra enviar agora. Tente de novo ou limpe e continue."
                else -> "Enviar log para o fornecedor? Vai direto, sem você precisar explicar nada."
            },
            color = Color(0xFFD4D4D8),
            fontSize = 13.sp,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state != SendState.SENT) {
                V41Button(
                    when (state) {
                        SendState.SENDING -> "Enviando…"
                        SendState.FAILED -> "Tentar enviar de novo"
                        else -> "Enviar log"
                    },
                    red = true,
                    modifier = Modifier.weight(1f),
                ) {
                    if (state != SendState.SENDING) {
                        state = SendState.SENDING
                        scope.launch {
                            state = if (LogSender.send(report)) SendState.SENT else SendState.FAILED
                        }
                    }
                }
            }
            V41Button("Limpar e continuar", modifier = Modifier.weight(1f)) {
                onClearAndContinue()
            }
        }
    }
}

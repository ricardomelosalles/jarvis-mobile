package com.jarvis.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class EstadoJarvis(val texto: String) {
    AGUARDANDO("Aguardando comando"),
    OUVINDO("Ouvindo..."),
    INTERPRETANDO("Interpretando..."),
    EXECUTANDO("Executando tarefa"),
    RESPONDENDO("Respondendo"),
    ESPERA("Em espera")
}

private val Ciano = Color(0xFF4FC3FF)
private val AzulForte = Color(0xFF1E5BFF)
private val Roxo = Color(0xFF7B4DFF)
private val Fundo = Color(0xFF02040A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TelaJarvis() }
    }
}

@Composable
fun TelaJarvis() {
    var estado by remember { mutableStateOf(EstadoJarvis.AGUARDANDO) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Fundo,
                    0.6f to Fundo,
                    1f to Color(0xFF0A2A6B)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "J.A.R.V.I.S.",
                color = Ciano.copy(alpha = 0.7f),
                fontSize = 14.sp,
                letterSpacing = 6.sp
            )
            Spacer(Modifier.weight(1f))

            NucleoHolografico(estado = estado, modifier = Modifier.size(220.dp))

            Spacer(Modifier.height(32.dp))
            Text("Olá, Ricardo", color = Color(0xFFB8C4D9), fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "Como posso ajudar\nvocê hoje?",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = 36.sp
            )
            Spacer(Modifier.height(16.dp))
            Text(estado.texto, color = Ciano, fontSize = 14.sp)

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .background(Color(0x33FFFFFF), RoundedCornerShape(30.dp))
                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(30.dp))
                    .clickable {
                        val todos = EstadoJarvis.entries
                        estado = todos[(estado.ordinal + 1) % todos.size]
                    }
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Toque ou diga \"Jarvis\"...",
                    color = Color(0xCCFFFFFF),
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                OndaDeVoz(ativa = estado == EstadoJarvis.OUVINDO)
            }
        }
    }
}

@Composable
fun NucleoHolografico(estado: EstadoJarvis, modifier: Modifier = Modifier) {
    val anim = rememberInfiniteTransition(label = "nucleo")
    val velocidade = when (estado) {
        EstadoJarvis.OUVINDO, EstadoJarvis.RESPONDENDO -> 2500
        EstadoJarvis.INTERPRETANDO, EstadoJarvis.EXECUTANDO -> 1200
        EstadoJarvis.ESPERA -> 9000
        else -> 5000
    }
    val giro by anim.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(velocidade, easing = LinearEasing)),
        label = "giro"
    )
    val pulso by anim.animateFloat(
        initialValue = 0.92f, targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "pulso"
    )
    val brilho = if (estado == EstadoJarvis.ESPERA) 0.4f else 1f

    Canvas(modifier = modifier) {
        val c = center
        val r = size.minDimension / 2f * 0.62f * pulso

        drawCircle(
            Brush.radialGradient(
                listOf(AzulForte.copy(alpha = 0.45f * brilho), Color.Transparent),
                center = c, radius = r * 1.9f
            ),
            radius = r * 1.9f, center = c
        )
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFF0B1A3A), Color(0xFF040814)),
                center = Offset(c.x - r * 0.3f, c.y - r * 0.3f), radius = r * 1.4f
            ),
            radius = r, center = c
        )
        rotate(giro, c) {
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(Color.Transparent, Ciano.copy(alpha = brilho), Color.Transparent), c
                ),
                startAngle = 0f, sweepAngle = 300f, useCenter = false,
                topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2),
                style = Stroke(width = r * 0.12f, cap = StrokeCap.Round)
            )
        }
        rotate(-giro * 1.4f, c) {
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(Color.Transparent, Roxo.copy(alpha = 0.9f * brilho), AzulForte, Color.Transparent), c
                ),
                startAngle = 40f, sweepAngle = 220f, useCenter = false,
                topLeft = Offset(c.x - r * 0.75f, c.y - r * 0.75f),
                size = Size(r * 1.5f, r * 1.5f),
                style = Stroke(width = r * 0.09f, cap = StrokeCap.Round)
            )
        }
        drawCircle(Ciano.copy(alpha = 0.5f * brilho), radius = r, center = c, style = Stroke(2f))
    }
}

@Composable
fun OndaDeVoz(ativa: Boolean) {
    val anim = rememberInfiniteTransition(label = "onda")
    val fase by anim.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "fase"
    )
    Canvas(modifier = Modifier.size(28.dp)) {
        val alturas = listOf(0.35f, 0.7f, 1f, 0.6f, 0.4f)
        val passo = size.width / (alturas.size + 1)
        alturas.forEachIndexed { i, h ->
            val mov = if (ativa) (if (i % 2 == 0) fase else 1f - fase) else 0.5f
            val altura = size.height * h * (0.5f + 0.5f * mov)
            val x = passo * (i + 1)
            drawLine(
                Color.White,
                start = Offset(x, center.y - altura / 2),
                end = Offset(x, center.y + altura / 2),
                strokeWidth = 4f, cap = StrokeCap.Round
            )
        }
    }
}

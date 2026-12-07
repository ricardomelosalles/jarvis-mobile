package com.jarvis.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Estados que a interface representa (seção 5 do projeto)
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

    private var painelVoz by mutableStateOf(false)
    private var avisos by mutableStateOf<List<Pair<String, () -> Unit>>>(emptyList())
    private var novidade by mutableStateOf<Atualizador.Novidade?>(null)

    private val pedirPermissoes =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (temPermissao(Manifest.permission.RECORD_AUDIO)) ligarServico()
            else Painel.legenda = "Preciso do microfone para ouvir você. Toque na barra para permitir."
            atualizarAvisos()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Box(Modifier.fillMaxSize()) {
                TelaJarvis(
                    estado = Painel.estado,
                    legenda = Painel.legenda,
                    avisos = avisos,
                    aoTocar = { tocarNaBarra() },
                    aoAbrirVoz = { if (Painel.assistente != null) painelVoz = true }
                )
                val a = Painel.assistente
                if (painelVoz && a != null) {
                    PainelVoz(assistente = a, aoFechar = { painelVoz = false })
                }
            }
        }
        pedirTudo()
    }

    override fun onResume() {
        super.onResume()
        atualizarAvisos()
        // Procura versão nova no GitHub (no máximo a cada 30 minutos)
        Atualizador.verificar { v ->
            novidade = v.novidade
            atualizarAvisos()
        }
    }

    private fun tocarNaBarra() {
        val a = Painel.assistente
        when {
            !temPermissao(Manifest.permission.RECORD_AUDIO) -> pedirTudo()
            a == null -> ligarServico()
            Painel.pausadoPeloUsuario -> enviarAoServico(JarvisServico.ACAO_RETOMAR)
            else -> a.acordar()
        }
    }

    private fun pedirTudo() {
        val lista = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 33) lista.add(Manifest.permission.POST_NOTIFICATIONS)
        val faltando = lista.filter { !temPermissao(it) }
        if (faltando.isEmpty()) ligarServico() else pedirPermissoes.launch(faltando.toTypedArray())
    }

    private fun ligarServico() {
        ContextCompat.startForegroundService(this, Intent(this, JarvisServico::class.java))
    }

    private fun enviarAoServico(acao: String) {
        ContextCompat.startForegroundService(this, Intent(this, JarvisServico::class.java).setAction(acao))
    }

    private fun temPermissao(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    // Ajustes que o Android não pede sozinho, mas o segundo plano precisa
    private fun atualizarAvisos() {
        val lista = mutableListOf<Pair<String, () -> Unit>>()
        novidade?.let { n ->
            lista.add("Nova versão do JARVIS (${n.nome}): toque para atualizar" to {
                Atualizador.baixarEInstalar(this) { Painel.legenda = it }
            })
        }
        if (!Settings.canDrawOverlays(this)) {
            lista.add("Permitir abrir apps em segundo plano" to {
                abrirAjuste(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
        }
        val energia = getSystemService(PowerManager::class.java)
        if (!energia.isIgnoringBatteryOptimizations(packageName)) {
            lista.add("Liberar a bateria para o JARVIS" to {
                abrirAjuste(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            })
        }
        avisos = lista
    }

    private fun abrirAjuste(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
}

@Composable
fun TelaJarvis(
    estado: EstadoJarvis,
    legenda: String,
    avisos: List<Pair<String, () -> Unit>>,
    aoTocar: () -> Unit,
    aoAbrirVoz: () -> Unit
) {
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
            Box(Modifier.fillMaxWidth()) {
                Text(
                    "J.A.R.V.I.S.",
                    color = Ciano.copy(alpha = 0.7f),
                    fontSize = 14.sp,
                    letterSpacing = 6.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
                Text(
                    "Voz",
                    color = Ciano,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .border(1.dp, Ciano.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .clickable { aoAbrirVoz() }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.weight(1f))

            NucleoHolografico(estado = estado, modifier = Modifier.size(200.dp))

            Spacer(Modifier.height(24.dp))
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
            if (legenda.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                // Texto rolável: respostas longas não ficam cortadas
                Box(
                    Modifier
                        .heightIn(max = 170.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        legenda,
                        color = Color(0xFFB8C4D9),
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // Ajustes pendentes para o segundo plano
            avisos.forEach { (texto, acao) ->
                Text(
                    "⚠ $texto",
                    color = Color(0xFFFFD27A),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0x66FFD27A), RoundedCornerShape(16.dp))
                        .clickable { acao() }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
                Spacer(Modifier.height(8.dp))
            }

            // Barra inferior: tocar chama o JARVIS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .background(Color(0x33FFFFFF), RoundedCornerShape(30.dp))
                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(30.dp))
                    .clickable { aoTocar() }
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

        // halo externo
        drawCircle(
            Brush.radialGradient(
                listOf(AzulForte.copy(alpha = 0.45f * brilho), Color.Transparent),
                center = c, radius = r * 1.9f
            ),
            radius = r * 1.9f, center = c
        )
        // esfera
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFF0B1A3A), Color(0xFF040814)),
                center = Offset(c.x - r * 0.3f, c.y - r * 0.3f), radius = r * 1.4f
            ),
            radius = r, center = c
        )
        // faixas luminosas girando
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
        // borda fina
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

@Composable
fun PainelVoz(assistente: Assistente, aoFechar: () -> Unit) {
    val vozes = remember { assistente.vozes() }
    var selecionada by remember { mutableStateOf(assistente.vozAtual()) }
    var tom by remember { mutableFloatStateOf(assistente.tom()) }
    var velocidade by remember { mutableFloatStateOf(assistente.velocidade()) }
    // Só a minha voz
    var cadastrada by remember { mutableStateOf(assistente.vozCadastrada()) }
    var ligada by remember { mutableStateOf(assistente.vozLigada()) }
    var exigencia by remember { mutableFloatStateOf(assistente.exigenciaVoz()) }
    var avisoVoz by remember { mutableStateOf("") }
    val coresSlider = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .clickable { aoFechar() }
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xFF0B1428), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Text("Voz do JARVIS", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Toque numa voz para ouvir. A escolha fica salva.",
                color = Color(0xFFB8C4D9), fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))

            if (vozes.isEmpty()) {
                Text("Nenhuma voz em português encontrada.", color = Color(0xFFB8C4D9), fontSize = 14.sp)
            } else {
                LazyColumn(Modifier.heightIn(max = 220.dp)) {
                    items(vozes) { voz ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selecionada = voz.nome
                                    assistente.escolherVoz(voz.nome)
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = voz.nome == selecionada,
                                onClick = {
                                    selecionada = voz.nome
                                    assistente.escolherVoz(voz.nome)
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = Ciano)
                            )
                            Text(voz.rotulo, color = Color.White, fontSize = 15.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("Tom: " + if (tom < 0.95f) "mais grave" else if (tom > 1.05f) "mais agudo" else "normal",
                color = Color.White, fontSize = 14.sp)
            Slider(
                value = tom,
                onValueChange = { tom = it },
                onValueChangeFinished = { assistente.ajustar(tom, velocidade) },
                valueRange = 0.5f..1.5f,
                colors = coresSlider
            )
            Text("Velocidade: " + if (velocidade < 0.9f) "mais devagar" else if (velocidade > 1.1f) "mais rápida" else "normal",
                color = Color.White, fontSize = 14.sp)
            Slider(
                value = velocidade,
                onValueChange = { velocidade = it },
                onValueChangeFinished = { assistente.ajustar(tom, velocidade) },
                valueRange = 0.6f..1.4f,
                colors = coresSlider
            )

            // ---------- Só a minha voz ----------
            Spacer(Modifier.height(8.dp))
            Text("Só a minha voz", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(
                when {
                    !cadastrada -> "Cadastre sua voz para o JARVIS atender só o senhor quando ouvir \"Jarvis\". Fique a uma distância normal do celular e diga \"Jarvis\" 8 vezes."
                    ligada -> "Ligado: outras vozes que disserem \"Jarvis\" são recusadas."
                    else -> "Desligado: atende qualquer voz."
                },
                color = Color(0xFFB8C4D9), fontSize = 13.sp
            )
            if (cadastrada) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Atender só a minha voz", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = ligada,
                        onCheckedChange = {
                            ligada = it
                            assistente.ligarVoz(it)
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = Ciano)
                    )
                }
                Text(
                    String.format(java.util.Locale("pt", "BR"), "Exigência: %.2f (mais alta recusa mais; se ele recusar o senhor, baixe um pouco)", exigencia),
                    color = Color.White, fontSize = 14.sp
                )
                Slider(
                    value = exigencia,
                    onValueChange = { exigencia = it },
                    onValueChangeFinished = { assistente.ajustarExigencia(exigencia) },
                    valueRange = 0.3f..0.9f,
                    colors = coresSlider
                )
            }
            if (avisoVoz.isNotEmpty()) {
                Text(avisoVoz, color = Color(0xFFFFB4A9), fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(
                    if (cadastrada) "Refazer cadastro" else "Cadastrar minha voz",
                    color = Ciano,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, Ciano, RoundedCornerShape(22.dp))
                        .clickable {
                            val erro = assistente.cadastrarVoz()
                            if (erro == null) aoFechar() else avisoVoz = erro
                        }
                        .padding(vertical = 12.dp)
                )
                if (cadastrada) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Apagar cadastro",
                        color = Color.White,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(22.dp))
                            .clickable {
                                assistente.apagarVoz()
                                cadastrada = false
                                ligada = false
                                avisoVoz = ""
                            }
                            .padding(vertical = 12.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(
                    "Ouvir",
                    color = Fundo,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .background(Ciano, RoundedCornerShape(22.dp))
                        .clickable { assistente.testarVoz() }
                        .padding(vertical = 12.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "Fechar",
                    color = Color.White,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(22.dp))
                        .clickable { aoFechar() }
                        .padding(vertical = 12.dp)
                )
            }
        }
    }
}        

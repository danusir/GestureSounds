package com.gesturearena

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.CompactButton
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlin.math.abs

private val BG = Color(0xFF101018)
private val GOLD = Color(0xFFFFD54F)
private val GRAY = Color(0xFFAAAAAA)
private val GREEN = Color(0xFF81C784)

class MainActivity : ComponentActivity() {
    private var onMic: (() -> Unit)? = null
    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) onMic?.invoke() else Hub.board.custom.status = "Нет доступа к микрофону"
        onMic = null
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hub.init(this)
        if (!Hub.bg) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)

        if (Hub.bg) startForegroundService(Intent(this, GestureService::class.java))

        setContent {
            MaterialTheme {
                App(onToggleBg = ::toggleBg, ensureMic = ::ensureMic)
            }
        }
    }

    private fun toggleBg(on: Boolean) {
        val i = Intent(this, GestureService::class.java)
        if (on) {
            Hub.saveBg(true)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            startForegroundService(i)
        } else {
            Hub.saveBg(false)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            stopService(i)
        }
        Hub.sync()
    }

    private fun ensureMic(then: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            then()
        } else {
            onMic = then
            micPerm.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onResume() {
        super.onResume()
        Hub.visible = true
        Hub.sync()
    }

    override fun onPause() {
        super.onPause()
        Hub.visible = false
        Hub.sync()   // если фон включён, датчики остаются
    }
}

@Composable
fun App(onToggleBg: (Boolean) -> Unit, ensureMic: (() -> Unit) -> Unit) {
    val board = Hub.board
    var screen by remember { mutableStateOf("main") }
    var slot by remember { mutableStateOf(GestureType.JAB) }

    BackHandler(enabled = screen != "main") {
        screen = when (screen) {
            "files" -> "slot"
            "slot" -> "custom"
            "test" -> "settings"
            else -> "main"
        }
    }

    when (screen) {
        "main" -> MainScreen(board, { screen = "cats" }, { screen = "settings" }) { screen = "custom" }
        "cats" -> CatsScreen(board) { screen = "main" }
        "settings" -> SettingsScreen(
            board, onToggleBg,
            onTest = { screen = "test" }, onCustom = { screen = "custom" }
        )
        "test" -> TestScreen(board)
        "custom" -> CustomScreen(board.custom) { slot = it; screen = "slot" }
        "slot" -> SlotScreen(board, slot, ensureMic) { screen = "files" }
        "files" -> FilesScreen(board, slot) { screen = "slot" }
    }
}

/** Главный экран: наверху категория (тап - список), в центре что делать, внизу стрелки и настройки. Крутилка тоже листает. */
@Composable
fun MainScreen(board: SoundBoard, onCats: () -> Unit, onSettings: () -> Unit, onCustom: () -> Unit) {
    val p = board.current
    val focus = remember { FocusRequester() }
    var acc by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Box(
        Modifier.fillMaxSize().background(BG)
            .onRotaryScrollEvent { e ->
                acc += e.verticalScrollPixels
                if (abs(acc) > 60f) {
                    board.next(if (acc > 0) 1 else -1)
                    acc = 0f
                }
                true
            }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) { detectDragGestures(onDragEnd = { board.onSwipe() }) { _, _ -> } },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(horizontal = 22.dp).padding(bottom = 22.dp)
                .then(if (p.custom) Modifier.clickable { onCustom() } else if (p.kind == Kind.COKE) Modifier.clickable { board.onSwipe() } else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "${board.categories[board.catIdx]} ▾  ${board.packIdx + 1}/${board.countInCat}",
                Modifier.clickable { onCats() }.padding(6.dp),
                fontSize = 11.sp, color = GOLD
            )
            Text(p.emoji, fontSize = 34.sp)
            Text(p.name, fontSize = 17.sp, textAlign = TextAlign.Center)
            Text(p.hint, fontSize = 11.sp, color = GRAY, textAlign = TextAlign.Center, maxLines = 3)
            val st = if (p.charge != null) "газ ${board.gas}/12" else board.status
            if (st.isNotEmpty()) Text(st, fontSize = 11.sp, color = GREEN, textAlign = TextAlign.Center, maxLines = 2)
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactButton(onClick = { board.next(-1) }) { Text("◀", fontSize = 20.sp) }
            CompactButton(onClick = onSettings) {
                Text(if (Hub.bg) "⚙🌙" else "⚙", fontSize = 16.sp, color = if (Hub.bg) GREEN else Color.White)
            }
            CompactButton(onClick = { board.next(1) }) { Text("▶", fontSize = 20.sp) }
        }
    }
}

@Composable
fun CatsScreen(board: SoundBoard, onDone: () -> Unit) {
    ScalingLazyColumn(Modifier.fillMaxSize().background(BG), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Text("Категория", fontSize = 13.sp, color = GOLD) }
        board.categories.forEachIndexed { i, name ->
            item {
                Chip(
                    onClick = { board.setCat(i); onDone() },
                    label = { Text(if (i == board.catIdx) "✔ $name" else name) }
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(
    board: SoundBoard,
    onToggleBg: (Boolean) -> Unit,
    onTest: () -> Unit,
    onCustom: () -> Unit
) {
    ScalingLazyColumn(Modifier.fillMaxSize().background(BG), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Text("⚙ Настройки", fontSize = 13.sp, color = GOLD) }
        item { Text("Чувствительность", fontSize = 10.sp, color = GRAY) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompactButton(onClick = { Hub.setSens(Hub.sens - 0.1f) }) { Text("−", fontSize = 18.sp) }
                Text("  ${(Hub.sens * 100).toInt()}%  ", fontSize = 14.sp)
                CompactButton(onClick = { Hub.setSens(Hub.sens + 0.1f) }) { Text("+", fontSize = 18.sp) }
            }
        }
        item { Chip(onClick = onTest, label = { Text("🧪 Тест жестов") }) }
        item { Chip(onClick = onCustom, label = { Text("🎙 Свои звуки") }) }
        item {
            Chip(
                onClick = { onToggleBg(!Hub.bg) },
                label = { Text("🌙 Работа в фоне") },
                secondaryLabel = { Text(if (Hub.bg) "включена" else "выключена", color = if (Hub.bg) GREEN else GRAY) }
            )
        }
        item {
            Text(
                "Замена встроенных звуков (adb push):\n${board.overrideDir?.absolutePath}\nимена - в файле _names.txt",
                fontSize = 8.sp, color = GRAY, textAlign = TextAlign.Center
            )
        }
    }
}

/** Все события с числами: тип жеста, пик ускорения (A), пик вращения (G), угол, доли осей. Звуки играют как обычно. */
@Composable
fun TestScreen(board: SoundBoard) {
    DisposableEffect(Unit) {
        board.testing = true
        onDispose { board.testing = false }
    }
    Column(
        Modifier.fillMaxSize().background(BG).padding(horizontal = 26.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("🧪 Тест", fontSize = 11.sp, color = GOLD)
        Text(board.debug, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 7)
    }
}

@Composable
fun CustomScreen(c: CustomStore, onPick: (GestureType) -> Unit) {
    ScalingLazyColumn(Modifier.fillMaxSize().background(BG), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Text("🎙 Свои звуки", fontSize = 13.sp, color = GOLD) }
        item { Text("выбери жест", fontSize = 9.sp, color = GRAY) }
        c.slots.forEach { t ->
            item {
                Chip(
                    onClick = { onPick(t) },
                    label = { Text(c.slotName(t)) },
                    secondaryLabel = { Text(if (c.has(t)) "✔ задан" else "пусто") }
                )
            }
        }
    }
}

@Composable
fun SlotScreen(board: SoundBoard, t: GestureType, ensureMic: (() -> Unit) -> Unit, onFiles: () -> Unit) {
    val c = board.custom
    ScalingLazyColumn(Modifier.fillMaxSize().background(BG), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Text(c.slotName(t), fontSize = 13.sp, color = GOLD) }
        if (c.status.isNotEmpty()) item { Text(c.status, fontSize = 10.sp, textAlign = TextAlign.Center) }
        item {
            Chip(
                onClick = {
                    ensureMic {
                        c.status = "🎙 Говори! ещё 3с"
                        c.record(t, 3) { ok -> if (ok) board.reloadCustom(t) }
                    }
                },
                label = { Text("🎙 Записать 3с") }
            )
        }
        item {
            Chip(
                onClick = onFiles,
                label = { Text("📁 Из файлов") },
                secondaryLabel = { Text("${c.importable().size} шт.") }
            )
        }
        item { Chip(onClick = { board.previewCustom(t) }, label = { Text("▶ Проверить") }, enabled = c.has(t)) }
        item {
            Chip(
                onClick = { c.clear(t); board.reloadCustom() },
                label = { Text("🗑 Убрать") },
                enabled = c.has(t)
            )
        }
    }
}

@Composable
fun FilesScreen(board: SoundBoard, t: GestureType, onDone: () -> Unit) {
    val c = board.custom
    val files = remember { c.importable() }
    ScalingLazyColumn(Modifier.fillMaxSize().background(BG), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Text("📁 Файлы", fontSize = 13.sp, color = GOLD) }
        if (files.isEmpty()) {
            item {
                Text(
                    "Пусто. Закинь звуки по adb в папку:\n${c.importDir?.absolutePath}",
                    fontSize = 9.sp, color = GRAY, textAlign = TextAlign.Center
                )
            }
        }
        files.forEach { f ->
            item {
                Chip(
                    onClick = {
                        if (c.import(t, f)) { board.reloadCustom(t); c.status = "✔ ${f.name}" }
                        else c.status = "Не получилось прочитать файл"
                        onDone()
                    },
                    label = { Text(f.name, maxLines = 1) }
                )
            }
        }
    }
}

package com.gesturearena

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gesturearena.GestureType.*
import java.io.File
import kotlin.random.Random

/** Звук с необязательной задержкой. */
data class Snd(val id: String, val delayMs: Long = 0)

/** Копим заряд тряской, выпускаем рывком (шампанское). */
data class Charge(val shake: String, val release: String, val need: Int = 4)

/** Как набор понимает жесты. MAP - просто "жест -> звук", остальное - особая логика. */
enum class Kind { MAP, RAPID, GUITAR, WAVE, MOTO, FISH, COKE, BLAST }

data class Pack(
    val cat: String,
    val name: String,
    val emoji: String,
    val hint: String,
    val map: Map<GestureType, List<Snd>> = emptyMap(),
    val kind: Kind = Kind.MAP,
    val extra: List<String> = emptyList(),   // звуки, которые нужны особой логике
    val charge: Charge? = null,
    val crit: String? = null,                // доп. звук, если рука была неподвижна 0.8с до рывка
    val custom: Boolean = false              // набор "Свои звуки"
)

private fun s(vararg ids: String) = ids.map { Snd(it) }
/** Любое резкое движение, кроме кручения. */
private fun anyHit(id: String) = mapOf(JAB to s(id), SWING to s(id), SLAP to s(id), TOSS to s(id))

val packs = listOf(
    // ---- Эффекты (как в обучалках Samsung) ----
    Pack("Эффекты", "Пистолет", "🔫", "Подними руку и резко опусти - бах", anyHit("pistol")),
    Pack("Эффекты", "Волна", "👋", "Помаши рукой из стороны в сторону", kind = Kind.WAVE, extra = listOf("cheer")),
    Pack("Эффекты", "Шлепок", "🖐", "Отмахнись рукой в сторону", anyHit("slap")),
    Pack("Эффекты", "Катана", "⚔️", "Взмах - удар, хлопок - парирование, рывок - укол", mapOf(
        SWING to s("sword_swish"), TOSS to s("sword_swish"), SLAP to s("sword_clang"), JAB to s("sword_stab"))),
    Pack("Эффекты", "Удочка", "🎣", "Закинь, замри и жди поклёвку", kind = Kind.FISH,
        extra = listOf("fish_cast", "fish_bite", "fish_hook", "fish_reel", "fish_escape")),
    Pack("Эффекты", "Кнут", "🤠", "Взмахни кнутом - щелчок", anyHit("whip_crack")),
    Pack("Эффекты", "Кола", "🥤", "Свайп по экрану - открыть, наклони руку - пить", kind = Kind.COKE,
        extra = listOf("coke_open", "coke_gulp")),
    Pack("Эффекты", "Автомат", "🪖", "Потряси рукой - очередь", kind = Kind.RAPID, extra = listOf("mg_shot")),
    Pack("Эффекты", "Энергошар", "🔵", "Замри - заряд, толкни вперёд - выстрел", kind = Kind.BLAST,
        extra = listOf("blast_charge", "blast_small", "blast_big")),
    Pack("Эффекты", "Бита", "⚾", "Замахнись и ударь дугой", mapOf(SWING to s("bat"), SLAP to s("bat"))),
    Pack("Эффекты", "Баскетбол", "🏀", "Щёлкни кистью - бросок, вниз - мяч об пол", mapOf(
        JAB to s("swish"), SWING to s("swish"), TOSS to s("ball_bounce"))),
    Pack("Эффекты", "Гитара", "🎸", "Бей рукой вверх-вниз, как по струнам", kind = Kind.GUITAR,
        extra = listOf("guitar_down", "guitar_up")),
    Pack("Эффекты", "Паутина", "🕸", "Толкни рукой вперёд", anyHit("web_thwip")),
    Pack("Эффекты", "Мотоцикл", "🏍", "Крути кистью, как газ на руле", kind = Kind.MOTO, extra = listOf("moto_rev")),

    // ---- Огнестрел ----
    Pack("Огнестрел", "Револьвер", "🤠", "рывок - выстрел", mapOf(JAB to s("revolver"))),
    Pack("Огнестрел", "Дробовик", "💥", "рывок - выстрел", mapOf(JAB to s("shotgun"))),
    Pack("Огнестрел", "Снайперка", "🎯", "замри, рывок - выстрел", mapOf(JAB to s("sniper"))),
    Pack("Огнестрел", "Бластер", "🛸", "рывок - лазер, взмах - меч", mapOf(JAB to s("laser"), SWING to s("saber"))),

    // ---- Бокс ----
    Pack("Бокс", "Бокс", "🥊", "рывок-джеб, взмах-хук, два рывка-серия, тряска-гонг", mapOf(
        JAB to s("punch_jab"), SWING to s("punch_hook"), SLAP to s("punch_body"),
        COMBO to s("box_combo"), SHAKE to s("bell"))),
    Pack("Бокс", "Груша", "🥋", "рывок, взмах, два рывка", mapOf(
        JAB to s("bag_hit"), SWING to s("bag_big"), COMBO to s("speedbag"))),

    // ---- Быт ----
    Pack("Быт", "Тапок", "🩴", "хлопок в сторону", mapOf(SLAP to s("slipper"))),
    Pack("Быт", "Мухобойка", "🪰", "хлопок или рывок", mapOf(SLAP to s("swat"), JAB to s("swat"))),
    Pack("Быт", "Шампанское", "🍾", "потряси, потом рывок", charge = Charge("champ_shake", "cork_pop")),
    Pack("Быт", "Молоток", "🔨", "рывок или вниз", mapOf(JAB to s("hammer"), TOSS to s("hammer"))),

    // ---- Спорт ----
    Pack("Спорт", "Теннис", "🎾", "взмах", mapOf(SWING to s("tennis"))),
    Pack("Спорт", "Гольф", "⛳", "взмах", mapOf(SWING to s("golf"))),
    Pack("Спорт", "Боулинг", "🎳", "бросок вниз", mapOf(TOSS to s("bowling"))),
    Pack("Спорт", "Пинг-понг", "🏓", "рывок или хлопок", mapOf(JAB to s("pingpong"), SLAP to s("pingpong"))),
    Pack("Спорт", "Дротик", "🎯", "замри, рывок - в яблочко", mapOf(JAB to s("dart_hit")), crit = "bullseye"),
    Pack("Спорт", "Рефери", "📣", "рывок - свисток", mapOf(JAB to s("whistle"))),

    // ---- Прочее ----
    Pack("Авто", "Авто", "🎲", "любой жест - свой звук", mapOf(
        JAB to s("pistol"), SLAP to s("slap"), SWING to s("bat"),
        TOSS to s("ball_bounce"), COMBO to s("box_combo"))),
    Pack("Свои", "Свои звуки", "🎙", "тап по названию - настроить", custom = true)
)

class SoundBoard(
    private val ctx: Context,
    private val prefs: SharedPreferences,
    private val vibrate: (Int) -> Unit
) : EngineOut {
    private val pool = SoundPool.Builder()
        .setMaxStreams(10)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).build()
    private val ids = HashMap<String, Int>()
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()

    /** Ставится из Hub после создания детектора: нужен для "замри" и позы руки. */
    @Volatile var engine: Engine? = null

    val categories = packs.map { it.cat }.distinct()
    var catIdx by mutableIntStateOf(0)
    var packIdx by mutableIntStateOf(0)
    var gas by mutableIntStateOf(0)
    var debug by mutableStateOf("сделай жест")
    var status by mutableStateOf("")       // что сейчас происходит в многошаговых эффектах
    @Volatile var testing = false          // экран "Тест" открыт: пишем все события

    val custom = CustomStore(ctx, prefs)
    var customMap by mutableStateOf<Map<GestureType, List<Snd>>>(emptyMap())
    private val customIds = HashMap<GestureType, Int>()
    private var previewSid = -1

    private var lastPlayMs = 0L
    private var lastShakeMs = 0L
    private var lastShakePlay = 0L
    private var lastJabMs = 0L
    private var lastRapidMs = 0L
    private var lastStrumMs = 0L
    private var lastCheerMs = 0L
    private var lastRevMs = 0L
    private val log = ArrayDeque<String>()

    val overrideDir: File? get() = ctx.getExternalFilesDir("override")?.also { it.mkdirs() }

    private fun overrideFile(name: String): File? =
        overrideDir?.listFiles { f -> f.isFile && f.nameWithoutExtension == name && f.extension.lowercase() in CustomStore.EXT }
            ?.firstOrNull()

    fun reloadCustom(previewSlot: GestureType? = null) {
        customIds.values.forEach { pool.unload(it) }
        customIds.clear()
        val m = HashMap<GestureType, List<Snd>>()
        for (t in custom.slots) {
            val key = "custom_${t.name}"
            val path = custom.path(t)
            if (path == null) { ids.remove(key); continue }
            val sid = pool.load(path, 1)
            customIds[t] = sid
            ids[key] = sid
            m[t] = listOf(Snd(key))
            if (t == previewSlot) previewSid = sid
        }
        customMap = m
    }

    fun previewCustom(t: GestureType) {
        ids["custom_${t.name}"]?.let { pool.play(it, 1f, 1f, 1, 0, 1f) }
    }

    private fun saveSel() { prefs.edit().putInt("cat3", catIdx).putInt("pack3", packIdx).apply() }

    private val inCat get() = packs.filter { it.cat == categories[catIdx] }
    val current get() = inCat[packIdx]
    val countInCat get() = inCat.size

    fun nextCat() { catIdx = (catIdx + 1) % categories.size; packIdx = 0; saveSel(); selectionChanged() }
    fun setCat(i: Int) { catIdx = i.coerceIn(0, categories.size - 1); packIdx = 0; saveSel(); selectionChanged() }
    fun next(dir: Int) { val n = inCat.size; packIdx = (packIdx + dir + n) % n; saveSel(); selectionChanged() }
    fun release() { handler.removeCallbacksAndMessages(null); pool.release() }

    private fun now() = System.currentTimeMillis()
    private fun play(id: String, vol: Float, rate: Float, delayMs: Long = 0): Int {
        val sid = ids[id] ?: return -1
        if (delayMs > 0) { handler.postDelayed({ pool.play(sid, vol, vol, 1, 0, rate) }, delayMs); return -1 }
        return pool.play(sid, vol, vol, 1, 0, rate)
    }

    private fun playSeq(seq: List<Snd>, power: Float) {
        val vol = (0.3f + power / 30f).coerceIn(0.35f, 1f)
        val rate = 0.95f + Random.nextFloat() * 0.1f
        seq.forEach { play(it.id, vol, rate, it.delayMs) }
        vibrate((20 + power * 2).toInt().coerceIn(20, 90))
    }

    private fun note(line: String) {
        if (!testing) return
        log.addFirst(line)
        while (log.size > 6) log.removeLast()
        debug = log.joinToString("\n")
    }

    // ---------------- смена набора: сбрасываем все многошаговые состояния ----------------
    private var fishState = 0       // 0 ждём заброс, 1 ждём поклёвку, 2 клюёт
    private var fishCount = 0
    private var cokeState = 0       // 0 закрыта, 1 открыта
    private var cokeSips = 0
    private var chargeStart = 0L
    private var chargeStream = -1
    private var lastBlast = 0L

    private val biteRun = Runnable { fishBite() }
    private val escapeRun = Runnable { fishEscape() }
    private val blastTick = object : Runnable {
        override fun run() { blastTickStep(); if (current.kind == Kind.BLAST) handler.postDelayed(this, 100) }
    }

    private fun selectionChanged() {
        handler.removeCallbacks(biteRun); handler.removeCallbacks(escapeRun); handler.removeCallbacks(blastTick)
        synchronized(lock) {
            fishState = 0; cokeState = 0; cokeSips = 0
            stopCharge()
        }
        gas = 0
        status = when (current.kind) {
            Kind.FISH -> "закинь удочку"
            Kind.COKE -> "банка закрыта: свайп по экрану"
            Kind.BLAST -> "замри - заряд"
            else -> ""
        }
        if (current.kind == Kind.BLAST) handler.postDelayed(blastTick, 100)
    }

    // ---------------- события движка ----------------
    override fun gesture(e: GestureEvent) { onGesture(e) }

    override fun tilt(on: Boolean) {
        note(if (on) "наклон" else "наклон назад")
        if (current.kind != Kind.COKE || !on) return
        synchronized(lock) {
            if (cokeState != 1) return
            val t = now()
            if (t - lastPlayMs < 1000) return
            lastPlayMs = t
            play("coke_gulp", 1f, 1f)
            vibrate(30)
            cokeSips++
            if (cokeSips >= 4) { cokeState = 0; cokeSips = 0; status = "пусто! свайп - новая банка" }
            else status = "глоток ${cokeSips}/4"
        }
    }

    /** Свайп (или тап) по экрану: открыть банку. */
    fun onSwipe() {
        if (current.kind != Kind.COKE) return
        synchronized(lock) {
            if (cokeState != 0) return
            cokeState = 1; cokeSips = 0
            play("coke_open", 1f, 1f)
            vibrate(50)
            status = "открыта! наклони руку - пей"
        }
    }

    override fun shake(amp: Float, streak: Int) {
        val t = now()
        val p = current
        note("тряска $streak ${amp.toInt()}")
        if (p.kind == Kind.RAPID) {
            if (t - lastRapidMs >= 75) {
                lastRapidMs = t
                play("mg_shot", (0.55f + amp / 40f).coerceIn(0.55f, 1f), 0.96f + Random.nextFloat() * 0.08f)
                vibrate(15)
            }
            return
        }
        val c = p.charge
        if (c != null) {
            if (t - lastPlayMs > 110) { play(c.shake, 0.8f, 1f); vibrate(10); lastPlayMs = t }
            gas = minOf(12, gas + 1)
            lastShakeMs = t
            return
        }
        if (p.kind != Kind.MAP) return
        val seq = (if (p.custom) customMap else p.map)[SHAKE] ?: return
        if (t - lastShakePlay > 1500) { playSeq(seq, amp); lastShakePlay = t }
    }

    override fun stroke(s: Stroke) {
        val t = now()
        note("ход ${if (s.dir > 0) "+" else "-"} ${"%.1f".format(s.amp)} ось${"xyz"[s.axis]} ${(s.share * 100).toInt()}% #${s.streak}")
        when (current.kind) {
            Kind.GUITAR -> if (t - lastStrumMs >= 90) {
                lastStrumMs = t
                play(if (s.dir < 0) "guitar_down" else "guitar_up", (0.45f + s.amp / 14f).coerceIn(0.45f, 1f), 1f)
                vibrate(15)
            }
            Kind.WAVE -> if (s.streak >= 2 && t - lastCheerMs > 3000) {
                lastCheerMs = t
                play("cheer", 0.85f, 1f)
                vibrate(40)
            }
            Kind.MOTO -> if (s.axis == 0 && s.share >= 0.6f && s.amp >= 3.5f / Tuning.sens && t - lastRevMs > 450) {
                lastRevMs = t
                play("moto_rev", (0.6f + s.amp / 20f).coerceIn(0.6f, 1f), (0.85f + 0.035f * s.amp).coerceIn(0.8f, 1.35f))
                vibrate(40)
            }
            else -> {}
        }
    }

    fun onGesture(ev: GestureEvent) {
        val t = now()
        val p = current
        val label = "${gestureLabel(ev.type)} ${ev.power.toInt()}"
        note("$label  ${ev.info}")
        if (!testing) debug = label

        when (p.kind) {
            Kind.FISH -> { fishGesture(ev); return }
            Kind.BLAST -> { blastGesture(ev); return }
            Kind.MAP -> {}
            else -> return   // автомат, гитара, волна, мотоцикл, кола: свои события
        }
        if (ev.type == TWIST) return

        val c = p.charge
        if (c != null) {
            if (gas >= c.need && t - lastShakeMs > 400) { play(c.release, 1f, 1f); vibrate(60); gas = 0 }
            return
        }

        val map = if (p.custom) customMap else p.map
        if (t - lastPlayMs < 110) return
        var type = ev.type
        if (type == JAB) {
            if (map.containsKey(COMBO) && t - lastJabMs < 600) type = COMBO
            lastJabMs = t
        }
        val seq = map[type] ?: return
        playSeq(seq, ev.power)
        if (type == JAB) p.crit?.let { if (ev.quietMs >= 800) play(it, 1f, 1f, 150) }
        lastPlayMs = t
    }

    // ---------------- удочка: заброс -> ждём -> клюёт -> подсечка ----------------
    private fun fishGesture(ev: GestureEvent) {
        if (ev.type == TWIST) return
        synchronized(lock) {
            when (fishState) {
                0 -> startCast(ev.power)
                1 -> if (ev.type == SWING) { handler.removeCallbacks(biteRun); startCast(ev.power) }
                2 -> {
                    handler.removeCallbacks(escapeRun)
                    fishState = 0; fishCount++
                    play("fish_hook", 1f, 1f)
                    play("fish_reel", 0.9f, 1f, 350)
                    vibrate(80)
                    status = "поймал! всего $fishCount. закинь снова"
                }
                else -> {}
            }
        }
    }

    private fun startCast(power: Float) {
        fishState = 1
        play("fish_cast", (0.5f + power / 40f).coerceIn(0.5f, 1f), 1f)
        vibrate(30)
        status = "ждём поклёвку... замри"
        handler.postDelayed(biteRun, 2500L + Random.nextLong(3500))
    }

    private fun fishBite() {
        synchronized(lock) {
            if (fishState != 1) return
            fishState = 2
            play("fish_bite", 1f, 1f)
            vibrate(120)
            handler.postDelayed({ vibrate(120) }, 250)
            status = "КЛЮЁТ! дёргай вверх!"
            handler.postDelayed(escapeRun, 2500)
        }
    }

    private fun fishEscape() {
        synchronized(lock) {
            if (fishState != 2) return
            fishState = 0
            play("fish_escape", 0.9f, 1f)
            status = "сорвалась... закинь снова"
        }
    }

    // ---------------- энергошар: замри (заряд) -> толчок (выстрел) ----------------
    private fun stopCharge() {
        if (chargeStream >= 0) pool.stop(chargeStream)
        chargeStream = -1
        chargeStart = 0L
    }

    private fun blastTickStep() {
        val eng = engine ?: return
        synchronized(lock) {
            val t = now()
            if (chargeStart == 0L) {
                val still = eng.stillMs(SystemClock.elapsedRealtimeNanos())
                if (Hub.visible && still >= 700 && eng.forearmHorizontal() && t - lastBlast > 2500) {
                    chargeStart = t
                    chargeStream = play("blast_charge", 0.8f, 1f)
                    status = "заряд... теперь толкни вперёд"
                }
            } else {
                val age = t - chargeStart
                if (age < 2000) vibrate(8)
                if (age > 4500) { stopCharge(); status = "замри - заряд" }
            }
        }
    }

    private fun blastGesture(ev: GestureEvent) {
        if (ev.type == TWIST) return
        synchronized(lock) {
            val t = now()
            if (t - lastBlast < 400) return
            val age = if (chargeStart == 0L) 0L else t - chargeStart
            stopCharge()
            lastBlast = t
            if (age >= 900) { play("blast_big", 1f, 1f); vibrate(100) }
            else { play("blast_small", 0.85f, 1f); vibrate(40) }
            status = "замри - заряд"
        }
    }

    // init стоит в конце класса: к этому моменту все поля уже созданы
    init {
        val names = packs.flatMap { p ->
            p.map.values.flatten().map { it.id } + p.extra + listOfNotNull(p.charge?.shake, p.charge?.release, p.crit)
        }.toSet()
        try { overrideDir?.let { File(it, "_names.txt").writeText(names.sorted().joinToString("\n")) } } catch (e: Exception) {}
        for (n in names) {
            val ov = overrideFile(n)
            if (ov != null) {
                ids[n] = pool.load(ov.absolutePath, 1)   // свой файл важнее встроенного
            } else {
                val res = ctx.resources.getIdentifier(n, "raw", ctx.packageName)
                if (res != 0) ids[n] = pool.load(ctx, res, 1)
            }
        }
        pool.setOnLoadCompleteListener { _, sid, st ->
            if (st == 0 && sid == previewSid) {
                previewSid = -1
                pool.play(sid, 1f, 1f, 1, 0, 1f)
            }
        }
        reloadCustom()
        catIdx = prefs.getInt("cat3", 0).coerceIn(0, categories.size - 1)
        packIdx = prefs.getInt("pack3", 0).coerceIn(0, inCat.size - 1)
        selectionChanged()
    }
}

package app.vivate.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import java.awt.Robot
import java.awt.event.KeyEvent
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * Vivate Desktop: game controllers as a remote. Each button is turned into the key the keyboard already uses
 * (arrows, Enter, Esc…), so every screen works with a controller exactly as with the keyboard.
 *
 * Windows: Xbox controllers and anything that acts as one (XInput: most pads, Steam Input, DS4Windows), up to 4.
 * Linux: every joystick the kernel shows (/dev/input/js0…): Xbox, PlayStation (DualShock 4, DualSense), 8BitDo,
 * Switch Pro and others, with the PlayStation layout recognised by its name.
 */
object Gamepads {
    private enum class Pad { UP, DOWN, LEFT, RIGHT, A, B, X, Y, LB, RB, LT, RT, BACK, START }

    private val keyFor = mapOf(
        Pad.UP to KeyEvent.VK_UP, Pad.DOWN to KeyEvent.VK_DOWN, Pad.LEFT to KeyEvent.VK_LEFT, Pad.RIGHT to KeyEvent.VK_RIGHT,
        Pad.A to KeyEvent.VK_ENTER, Pad.B to KeyEvent.VK_ESCAPE, Pad.X to KeyEvent.VK_CONTEXT_MENU, Pad.Y to KeyEvent.VK_F,
        Pad.LB to KeyEvent.VK_PAGE_DOWN, Pad.RB to KeyEvent.VK_PAGE_UP, Pad.LT to KeyEvent.VK_MINUS, Pad.RT to KeyEvent.VK_EQUALS,
        Pad.BACK to KeyEvent.VK_BACK_SPACE, Pad.START to KeyEvent.VK_SPACE,
    )
    /** Held directions repeat like a held key. */
    private val repeats = setOf(Pad.UP, Pad.DOWN, Pad.LEFT, Pad.RIGHT, Pad.LT, Pad.RT)

    @Volatile private var running = false
    private val robot by lazy { runCatching { Robot() }.getOrNull() }
    private val windows = System.getProperty("os.name").lowercase().contains("win")

    fun start() {
        if (running) return
        running = true
        if (windows) thread(name = "xinput", isDaemon = true) { runCatching { xinputLoop() } }
        else thread(name = "joystick", isDaemon = true) { runCatching { linuxLoop() } }
    }

    fun stop() { running = false }

    // --- Turning held buttons into key presses (with repeat for directions)
    private class Held { val since = HashMap<Pad, Long>(); val last = HashMap<Pad, Long>() }

    private fun apply(held: Held, down: Set<Pad>) {
        val now = System.currentTimeMillis()
        for (p in down) {
            val since = held.since[p]
            if (since == null) { held.since[p] = now; held.last[p] = now; press(p) }
            else if (p in repeats && now - since > REPEAT_DELAY && now - (held.last[p] ?: 0) > REPEAT_EVERY) { held.last[p] = now; press(p) }
        }
        held.since.keys.retainAll(down)
        held.last.keys.retainAll(down)
    }

    private fun press(p: Pad) {
        val key = keyFor[p] ?: return
        val r = robot ?: return
        // Only while Vivate is the window in front: the presses would otherwise go to whatever program is.
        if (java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow == null) return
        runCatching { r.keyPress(key); r.keyRelease(key) }
    }

    // --- Windows: XInput
    @Suppress("FunctionName")
    private interface XInput : Library { fun XInputGetState(index: Int, state: XInputState): Int }

    @Structure.FieldOrder("dwPacketNumber", "wButtons", "bLeftTrigger", "bRightTrigger", "sThumbLX", "sThumbLY", "sThumbRX", "sThumbRY")
    class XInputState : Structure() {
        @JvmField var dwPacketNumber: Int = 0
        @JvmField var wButtons: Short = 0
        @JvmField var bLeftTrigger: Byte = 0
        @JvmField var bRightTrigger: Byte = 0
        @JvmField var sThumbLX: Short = 0
        @JvmField var sThumbLY: Short = 0
        @JvmField var sThumbRX: Short = 0
        @JvmField var sThumbRY: Short = 0
    }

    private fun xinputLoop() {
        val lib = listOf("xinput1_4", "xinput1_3", "xinput9_1_0").firstNotNullOfOrNull { runCatching { Native.load(it, XInput::class.java) }.getOrNull() } ?: return
        val held = List(4) { Held() }
        val state = XInputState()
        var idle = 0
        while (running) {
            var any = false
            for (i in 0 until 4) {
                if (lib.XInputGetState(i, state) != 0) { apply(held[i], emptySet()); continue }
                any = true
                val b = state.wButtons.toInt() and 0xFFFF
                val lx = state.sThumbLX.toInt()
                val ly = state.sThumbLY.toInt()
                val down = buildSet {
                    if (b and 0x0001 != 0 || ly > STICK) add(Pad.UP)
                    if (b and 0x0002 != 0 || ly < -STICK) add(Pad.DOWN)
                    if (b and 0x0004 != 0 || lx < -STICK) add(Pad.LEFT)
                    if (b and 0x0008 != 0 || lx > STICK) add(Pad.RIGHT)
                    if (b and 0x0010 != 0) add(Pad.START)
                    if (b and 0x0020 != 0) add(Pad.BACK)
                    if (b and 0x0100 != 0) add(Pad.LB)
                    if (b and 0x0200 != 0) add(Pad.RB)
                    if (b and 0x1000 != 0) add(Pad.A)
                    if (b and 0x2000 != 0) add(Pad.B)
                    if (b and 0x4000 != 0) add(Pad.X)
                    if (b and 0x8000 != 0) add(Pad.Y)
                    if ((state.bLeftTrigger.toInt() and 0xFF) > TRIGGER) add(Pad.LT)
                    if ((state.bRightTrigger.toInt() and 0xFF) > TRIGGER) add(Pad.RT)
                }
                apply(held[i], down)
            }
            // No controller: look less often.
            idle = if (any) 0 else idle + 1
            Thread.sleep(if (idle > 50) 1000 else 16)
        }
    }

    // --- Linux: the kernel's joystick devices (8-byte events: time, value, type, number)
    private fun linuxLoop() {
        val watching = HashSet<String>()
        while (running) {
            File("/dev/input").listFiles { f -> f.name.matches(Regex("js\\d+")) }.orEmpty().forEach { f ->
                if (f.canRead() && watching.add(f.name)) thread(name = "joystick-${f.name}", isDaemon = true) {
                    runCatching { readJoystick(f) }
                    synchronized(watching) { watching.remove(f.name) }
                }
            }
            Thread.sleep(2000)
        }
    }

    private fun readJoystick(dev: File) {
        val name = runCatching { File("/sys/class/input/${dev.name}/device/name").readText().trim() }.getOrDefault("")
        val playstation = Regex("sony|playstation|dualsense|dualshock|wireless controller", RegexOption.IGNORE_CASE).containsMatchIn(name)
        // Button numbers: Xbox-style (xpad, 8BitDo in X mode…) or PlayStation (hid-playstation / hid-sony).
        val buttons = if (playstation) mapOf(0 to Pad.A, 1 to Pad.B, 2 to Pad.Y, 3 to Pad.X, 4 to Pad.LB, 5 to Pad.RB, 6 to Pad.LT, 7 to Pad.RT, 8 to Pad.BACK, 9 to Pad.START)
            else mapOf(0 to Pad.A, 1 to Pad.B, 2 to Pad.X, 3 to Pad.Y, 4 to Pad.LB, 5 to Pad.RB, 6 to Pad.BACK, 7 to Pad.START)
        val down = HashSet<Pad>()
        val axes = HashMap<Int, Int>()
        val held = Held()
        DataInputStream(FileInputStream(dev)).use { input ->
            val buf = ByteArray(8)
            // Events arrive as they happen; a timer thread repeats held directions.
            val ticker = thread(isDaemon = true) {
                runCatching { while (running) { synchronized(down) { apply(held, down.toSet()) }; Thread.sleep(16) } }
            }
            while (running) {
                input.readFully(buf)
                val value = ((buf[5].toInt() shl 8) or (buf[4].toInt() and 0xFF)).toShort().toInt()
                val type = buf[6].toInt() and 0x7F // 0x80 = the starting state, read like the rest
                val number = buf[7].toInt() and 0xFF
                synchronized(down) {
                    when (type) {
                        1 -> buttons[number]?.let { if (value != 0) down += it else down -= it }
                        2 -> {
                            axes[number] = value
                            fun axis(n: Int) = axes[n] ?: 0
                            // Left stick 0/1 and the D-pad as axes 6/7; triggers 2 and 5 (Xbox) rest at -32767.
                            val x = if (axis(6) != 0) axis(6) else axis(0)
                            val y = if (axis(7) != 0) axis(7) else axis(1)
                            fun set(p: Pad, on: Boolean) { if (on) down += p else down -= p }
                            set(Pad.LEFT, x < -STICK); set(Pad.RIGHT, x > STICK)
                            set(Pad.UP, y < -STICK); set(Pad.DOWN, y > STICK)
                            if (!playstation) { set(Pad.LT, axis(2) > 0); set(Pad.RT, axis(5) > 0) }
                        }
                    }
                }
            }
            ticker.interrupt()
        }
    }

    private const val STICK = 16_000
    private const val TRIGGER = 120
    private const val REPEAT_DELAY = 400L
    private const val REPEAT_EVERY = 120L
}

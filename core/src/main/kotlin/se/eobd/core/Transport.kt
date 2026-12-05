package se.eobd.core

/** Lågnivå-I/O mot K-line. Implementeras av UsbTransport (riktig) och FakeTransport (test). */
interface Transport : AutoCloseable {
    fun open()
    fun setBaudRate(baud: Int)
    /** true = linjen dras låg (break), false = hög. */
    fun setBreak(on: Boolean)
    fun write(data: ByteArray)
    /** Läser en byte; returnerar -1 vid timeout. */
    fun readByte(timeoutMs: Int): Int
    fun purge()
    /** Väntar; fake-transport använder virtuell tid. */
    fun delay(ms: Long)
}

enum class Direction { TX, RX, INFO }

/** Rålogg-händelse med tidsstämpel. */
data class LogEntry(val timeMs: Long, val dir: Direction, val text: String)

class RawLog(private val clock: () -> Long = System::currentTimeMillis) {
    private val entries = mutableListOf<LogEntry>()
    @Synchronized fun add(dir: Direction, bytes: ByteArray) = add(dir, bytes.toHex())
    @Synchronized fun add(dir: Direction, text: String) { entries += LogEntry(clock(), dir, text) }
    @Synchronized fun snapshot(): List<LogEntry> = entries.toList()
    @Synchronized fun export(): String = entries.joinToString("\n") { "${it.timeMs};${it.dir};${it.text}" }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

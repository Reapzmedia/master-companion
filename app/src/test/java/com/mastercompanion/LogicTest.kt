package com.mastercompanion

import com.mastercompanion.data.battery.ChargeAction
import com.mastercompanion.data.battery.CurrentScale
import com.mastercompanion.data.battery.chargeAction
import com.mastercompanion.data.battery.toVolts
import com.mastercompanion.data.lyrics.Lyrics
import com.mastercompanion.data.lyrics.LyricsRepository
import com.mastercompanion.data.pc.Pairing
import com.mastercompanion.data.pc.PcScanner
import com.mastercompanion.data.pc.RelayCodec
import com.mastercompanion.data.pc.RelayMessage
import com.mastercompanion.data.pc.WolSender
import com.mastercompanion.data.update.UpdateRepository
import com.mastercompanion.ui.home.inWords
import com.mastercompanion.ui.music.posterRows
import com.mastercompanion.data.spotify.waitText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun `Huawei milliamps are not read as microamps`() {
        val huawei = CurrentScale(vendorMilliamps = true)
        assertEquals(1.42f, huawei.toAmps(1420)!!, 0.001f)
        assertEquals(0.045f, huawei.toAmps(45)!!, 0.001f)
        // Even there, a number this big can only be microamps, and that is remembered.
        assertEquals(1.2f, huawei.toAmps(1_200_000)!!, 0.001f)
        assertEquals(0.009f, huawei.toAmps(9_000)!!, 0.001f)
        assertEquals(0.002f, CurrentScale(vendorMilliamps = false).toAmps(2_000)!!, 0.0001f)
        assertNull(huawei.toAmps(Long.MIN_VALUE))
        assertNull(huawei.toAmps(null))
    }

    @Test fun `voltage units`() {
        assertEquals(4.2f, toVolts(4_200_000)!!, 0.001f)
        assertEquals(4.2f, toVolts(4_200)!!, 0.001f)
        assertNull(toVolts(0))
        assertNull(toVolts(null))
    }

    @Test fun `charge limit stops, holds and resumes`() {
        fun at(level: Int, held: Boolean, plugged: Boolean = true, enabled: Boolean = true) = chargeAction(level, plugged, held, enabled, 80, 75)
        assertEquals(ChargeAction.NONE, at(79, held = false))
        assertEquals(ChargeAction.HOLD, at(80, held = false))
        assertEquals(ChargeAction.NONE, at(78, held = true))
        assertEquals(ChargeAction.RELEASE, at(75, held = true))
        assertEquals(ChargeAction.RELEASE, at(80, held = true, enabled = false))
        assertEquals(ChargeAction.RELEASE, at(80, held = true, plugged = false))
    }

    @Test fun `magic packet and MAC formats`() {
        val packet = WolSender.magicPacket("a1-b2-c3-d4-e5-f6")!!
        assertEquals(102, packet.size)
        assertTrue(packet.take(6).all { it == (-1).toByte() })
        assertEquals("A1B2C3D4E5F6".repeat(16), packet.drop(6).joinToString("") { "%02X".format(it) })
        assertEquals("A1:B2:C3:D4:E5:F6", WolSender.normalizeMac("a1b2c3d4e5f6"))
        assertNull(WolSender.normalizeMac("00:00:00:00:00:00"))
        assertNull(WolSender.normalizeMac("A1:B2:C3"))
    }

    @Test fun `NetBIOS reply gives name and MAC`() {
        fun name(text: String, suffix: Int, group: Boolean) =
            text.padEnd(15).toByteArray() + byteArrayOf(suffix.toByte(), if (group) 0x84.toByte() else 4, 0)
        val reply = ByteArray(56) + byteArrayOf(2) + name("WORKGROUP", 0, true) + name("DESKTOP-1", 0, false) +
            byteArrayOf(0xA1.toByte(), 2, 3, 4, 5, 6) + ByteArray(40)
        assertEquals("DESKTOP-1" to "A1:02:03:04:05:06", PcScanner.parseReply(reply))
        assertNull(PcScanner.parseReply(reply.copyOf(80)))
        assertEquals(50, PcScanner.QUERY.size)
    }

    private val key = "00112233445566778899aabbccddeeff0011223344556677"

    @Test fun `relay messages match the Python hub`() {
        // The same strings are checked in pc/relay/test_wake_relay.py.
        assertEquals("mc-e6cf8eede2e62d3a99b31eb567d13c5e000f3919", RelayCodec.topic(key))
        val encoded = "eyJ0eXBlIjoid2FrZSIsImlkIjoiYWJjIiwidHMiOjE3MDAwMDAwMDB9.f5eb4172af861720ed5280495bf97a84f1cda03c89b602a6ee6324f021715897"
        val message = RelayMessage("wake", "abc", 1_700_000_000)
        assertEquals(encoded, RelayCodec.encode(message, key))
        assertEquals(message, RelayCodec.decode(encoded, key, 1_700_000_060))
    }

    @Test fun `relay rejects forged, altered and old messages`() {
        val good = RelayCodec.encode(RelayMessage("wake", "abc", 1000), key)
        assertNull(RelayCodec.decode(good, key.reversed(), 1000))
        assertNull(RelayCodec.decode(good.dropLast(1) + "x", key, 1000))
        assertNull(RelayCodec.decode(good, key, 1121))
        assertNull(RelayCodec.decode("nonsense", key, 1000))
    }

    @Test fun `pairing code round trip`() {
        val pairing = Pairing.create()
        assertEquals(pairing, Pairing.parse(pairing.toString()))
        assertNull(Pairing.parse("mcwake1|https://ntfy.sh|short"))
        assertNull(Pairing.parse("https://example.com"))
    }

    @Test fun `synced lyrics`() {
        val lines = LyricsRepository.parseLrc("[ar:Someone]\n[00:12.5]One\n[01:02.25][00:20.123]Twice\n[00:30]")
        assertEquals(listOf(12_500L, 20_123L, 30_000L, 62_250L), lines.map { it.atMs })
        val lyrics = Lyrics(lines, synced = true)
        assertEquals(-1, lyrics.lineAt(0))
        assertEquals(0, lyrics.lineAt(12_500))
        assertEquals(3, lyrics.lineAt(999_999))
        assertEquals(-1, Lyrics(lines, synced = false).lineAt(20_000))
    }

    @Test fun `titles are cleaned for searching`() {
        assertEquals("Song", LyricsRepository.cleanTitle("Song (feat. Other) - Remastered 2011"))
        assertEquals("Song (Part Two)", LyricsRepository.cleanTitle("Song (Part Two)"))
        assertEquals("Live", LyricsRepository.cleanTitle("Live"))
        assertEquals("Simon & Garfunkel", LyricsRepository.mainArtist("Simon & Garfunkel"))
    }

    @Test fun `long waits are given in hours`() {
        assertEquals("30 seconds", waitText(29_500))
        assertEquals("12 minutes", waitText(12 * 60_000L - 500))
        assertEquals("10 hours", waitText(600 * 60_000L - 500))
    }

    @Test fun `poster rows keep every word`() {
        for (line in listOf("Hey", "Hello there", "I count the windows one by one", "And a much longer line that somebody has to sing in a single breath tonight", "Supercalifragilistic")) {
            val rows = posterRows(line)
            assertEquals(line, rows.joinToString(" "))
            assertTrue(rows.size in 1..4 && rows.all { it.isNotBlank() })
        }
    }

    @Test fun `version compare`() {
        assertTrue(UpdateRepository.isNewer("v2.0.10", "2.0.9"))
        assertTrue(UpdateRepository.isNewer("v2.1", "2.0.9"))
        assertFalse(UpdateRepository.isNewer("v2.0", "2.0.0"))
        assertFalse(UpdateRepository.isNewer("v1.0.6", "2.0.0"))
    }

    @Test fun `time in words`() {
        assertEquals(listOf("half past", "ten"), inWords(22, 28))
        assertEquals(listOf("quarter to", "one"), inWords(12, 45))
        assertEquals(listOf("twelve", "o'clock"), inWords(23, 58))
        for (h in 0..23) for (m in 0..59) assertNotNull(inWords(h, m).also { assertFalse(it.any { w -> "null" in w }) })
    }
}

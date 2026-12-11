package com.thientn.zombierun.shared

import com.thientn.zombierun.core.SessionEnd
import com.thientn.zombierun.core.WatchBlip
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkCodecTest {
    private val st = WatchState(
        ph = "running", el = 61, rem = 239, dist = 180, pace = 340, th = "approach", nd = 72, nb = 45, hd = true,
        zs = listOf(WatchBlip(45, 72, "walker"), WatchBlip(200, 140, "tank")), lang = "ja", mock = true,
        exp = 12, rx = 1, us = listOf("freeze"), fz = null, cd = 4,
    )

    private fun roundTrip(m: LinkMsg) {
        val json = LinkCodec.encode(m)
        assertTrue(json.contains("\"k\":\"${m.kind}\""), json)
        assertTrue(json.contains("\"v\":$APPLE_LINK_VERSION"), json)
        assertEquals(m, LinkCodec.decode(json))
        assertEquals(m.kind, LinkCodec.kindOf(json))
        assertEquals(APPLE_LINK_VERSION, LinkCodec.versionOf(json))
    }

    @Test
    fun allKindsRoundTrip() {
        roundTrip(LinkMsg.State("p1-1", 7, st))
        roundTrip(LinkMsg.Event("p1-1", WatchEvent("danger", "Nguy hiểm!")))
        roundTrip(LinkMsg.Event("p1-1", WatchEvent("warning", null)))
        roundTrip(LinkMsg.Context("p1-1", 8, "running", null))
        roundTrip(LinkMsg.Context("p1-1", 9, "ended", SessionEnd(123L, st.copy(ph = "ended"))))
        roundTrip(LinkMsg.Command("use:bomb"))
        roundTrip(LinkMsg.CommandAck("ok", null))
        roundTrip(LinkMsg.CommandAck("rejected", "Chưa đủ EXP"))
        roundTrip(LinkMsg.HeartRate(151))
        roundTrip(LinkMsg.Run("""{"id":"run-abc","startedAt":1,"endedAt":2,"distanceM":3.0,"durationS":4.0,"avgSpeedMps":0.75,"result":"SURVIVED","mock":false}"""))
        roundTrip(LinkMsg.RunAck("run-abc", "imported"))
        roundTrip(LinkMsg.WatchContext(true, "w-1"))
        roundTrip(LinkMsg.WatchContext(false, null))
    }

    @Test
    fun envelopeShapeMatchesSpec() {
        val j = LinkCodec.encode(LinkMsg.State("s", 3, st))
        assertTrue(j.startsWith("{\"k\":\"st\",\"v\":1,\"sid\":\"s\",\"seq\":3,\"s\":{"), j)
        assertEquals("""{"k":"cmd","v":1,"c":"pause"}""", LinkCodec.encode(LinkMsg.Command("pause")))
        assertEquals("""{"k":"ack","v":1,"r":"ok"}""", LinkCodec.encode(LinkMsg.CommandAck("ok", null)))
        assertEquals("""{"k":"hr","v":1,"bpm":120}""", LinkCodec.encode(LinkMsg.HeartRate(120)))
        assertEquals("""{"k":"rack","v":1,"id":"r1","st":"quarantined"}""", LinkCodec.encode(LinkMsg.RunAck("r1", "quarantined")))
        // RunRecord nhúng dạng object, không phải chuỗi.
        assertTrue(LinkCodec.encode(LinkMsg.Run("""{"id":"x"}""")).contains("\"rec\":{\"id\":\"x\"}"))
    }

    @Test
    fun unknownVersionAndGarbageDecodeToNull() {
        assertNull(LinkCodec.decode("""{"k":"cmd","v":2,"c":"pause"}"""))
        assertNull(LinkCodec.decode("""{"k":"cmd","c":"pause"}"""))
        assertNull(LinkCodec.decode("""{"k":"cmd","v":"1","c":"pause"}"""))
        assertNull(LinkCodec.decode("""{"k":"zzz","v":1}"""))
        assertNull(LinkCodec.decode("""{"k":"st","v":1,"sid":"a","seq":1}""")) // thiếu s
        assertNull(LinkCodec.decode("""{"k":"st","v":1,"sid":"a","seq":1,"s":{"bad":true}}"""))
        assertNull(LinkCodec.decode("""{"k":"hr","v":1,"bpm":"x"}"""))
        assertNull(LinkCodec.decode("not json"))
        assertNull(LinkCodec.decode("[1,2]"))
        assertNull(LinkCodec.decode(""))
        assertNull(LinkCodec.kindOf("garbage"))
        // Phiên bản khác vẫn đọc được "k" (để định tuyến gói run sang cách ly).
        assertEquals("run", LinkCodec.kindOf("""{"k":"run","v":9,"rec":{"id":"q"}}"""))
        assertEquals(9, LinkCodec.versionOf("""{"k":"run","v":9,"rec":{"id":"q"}}"""))
    }

    @Test
    fun runRecordExtraction() {
        assertEquals("""{"id":"q","x":1}""", LinkCodec.runRecordJson("""{"k":"run","v":9,"rec":{"id":"q","x":1}}"""))
        assertEquals("raw", LinkCodec.runRecordJson("""{"k":"run","v":1,"rec":"raw"}"""))
        assertNull(LinkCodec.runRecordJson("""{"k":"st","v":1}"""))
        assertNull(LinkCodec.runRecordJson("""{"id":"q"}"""))
        assertEquals("q", LinkCodec.runIdOf("""{"k":"run","v":9,"rec":{"id":"q"}}"""))
        assertEquals("r2", LinkCodec.runIdOf("""{"id":"r2","startedAt":"bad"}"""))
        assertNull(LinkCodec.runIdOf("""{"k":"run","v":1,"rec":{"x":1}}"""))
        assertNull(LinkCodec.runIdOf("garbage"))
    }
}

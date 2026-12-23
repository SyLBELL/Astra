package com.astra.app.session

import com.astra.app.data.AstraJson
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMetaTest {
    @Test
    fun missingLocationRoundTrips() {
        val decoded = AstraJson.decodeFromString<SessionMeta>(AstraJson.encodeToString(SessionMeta()))
        assertNull(decoded.lat)
        assertNull(decoded.lon)
    }

    @Test
    fun coordinatesRoundTrip() {
        val meta = SessionMeta(lat = -6.2, lon = 106.8)
        assertEquals(meta, AstraJson.decodeFromString<SessionMeta>(AstraJson.encodeToString(meta)))
    }
}

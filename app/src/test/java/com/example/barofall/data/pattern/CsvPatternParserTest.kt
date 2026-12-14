package com.example.barofall.data.pattern

import com.example.barofall.domain.model.LanMessage
import com.example.barofall.domain.model.PostureState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CsvPatternParserTest {

    @Test
    fun `parse reads valid csv rows and skips header and malformed rows`() {
        val csv = """
            timestamp_ms,ax,ay,az,gx,gy,gz,pressure_hpa,base_pressure_hpa,label
            # comment line
            0,0.1,9.8,0.2,0.0,0.0,0.0,1013.13,1013.25,STANDING
            bad,row,only
            20,0.5,25.0,3.2,3.1,0.5,0.2,1013.24,1013.25,FALL_DETECTED
        """.trimIndent()

        val seq = CsvPatternParser.parse("test.csv", csv.lineSequence())
        assertEquals("test.csv", seq.name)
        assertEquals(2, seq.records.size)
        assertEquals(PostureState.STANDING, seq.records[0].label)
        assertEquals(PostureState.FALL_DETECTED, seq.records[1].label)
        assertEquals(1013.25f, seq.basePressureHpa)
    }

    @Test
    fun `formatCsv round-trips parsed records`() {
        val originalCsv = """
            timestamp_ms,ax,ay,az,gx,gy,gz,pressure_hpa,base_pressure_hpa,label
            100,0.2,9.7,0.3,0.1,0.2,0.3,1013.10,1013.25,WALKING
        """.trimIndent()
        val parsed = CsvPatternParser.parse("walk.csv", originalCsv.lineSequence())
        val formatted = CsvPatternParser.formatCsv(parsed.records)
        val reparsed = CsvPatternParser.parse("walk.csv", formatted.lineSequence())

        assertEquals(parsed.records, reparsed.records)
    }

    @Test
    fun `lan message serialization encodes expected fields`() {
        val json = Json { encodeDefaults = true }
        val alert: LanMessage = LanMessage.FallAlert(
            senderName = "UserPhone",
            relativeAltitudeM = 0.12f,
            confidence = 0.91f,
            timestampMs = 1734000005000L
        )
        val encoded = json.encodeToString(alert)
        assertTrue(encoded.contains("FALL_ALERT"))
        assertTrue(encoded.contains("UserPhone"))
        val decoded = json.decodeFromString<LanMessage>(encoded)
        assertEquals(alert, decoded)
    }
}

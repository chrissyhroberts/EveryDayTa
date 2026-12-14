package com.everydayta.app

import java.util.Base64
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Test

class ProvisioningInstrumentedTest {
    @Test fun compressedCollectSettingsDecodeToSanitisedKoboDestination() {
        val source = """{"general":{"server_url":"https://kc-eu.kobotoolbox.org/","username":"collector","password":"secret"},"admin":{}}"""
        val deflater = Deflater().apply { setInput(source.toByteArray()); finish() }
        val compressed = ByteArray(512)
        val size = deflater.deflate(compressed)
        deflater.end()
        val encoded = Base64.getEncoder().encodeToString(compressed.copyOf(size))
        val decoded = ProvisioningDecoder.decode(encoded)
        assertEquals(SyncProvider.KOBO, decoded.provider)
        assertEquals("https://kc-eu.kobotoolbox.org", decoded.serverUrl)
        assertEquals("collector", decoded.credentials.username)
        assertEquals("secret", decoded.credentials.password)
    }

    @Test fun compressedCentralAppUserSettingsDecodeToOdkDestination() {
        val source = """{"general":{"server_url":"https://central.example/v1/key/SECRET/projects/7"},"admin":{},"project":{"name":"EveryDayTa"}}"""
        val deflater = Deflater().apply { setInput(source.toByteArray()); finish() }
        val compressed = ByteArray(512)
        val size = deflater.deflate(compressed)
        deflater.end()
        val encoded = Base64.getEncoder().encodeToString(compressed.copyOf(size))
        val decoded = ProvisioningDecoder.decode(encoded)
        assertEquals(SyncProvider.ODK_CENTRAL, decoded.provider)
        assertEquals("https://central.example", decoded.serverUrl)
        assertEquals("https://central.example/v1/key/SECRET/projects/7", decoded.credentials.appUserUrl)
    }
}

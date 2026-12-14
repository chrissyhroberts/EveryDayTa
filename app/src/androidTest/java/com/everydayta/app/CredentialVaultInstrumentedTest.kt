package com.everydayta.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CredentialVaultInstrumentedTest {
    private lateinit var vault: SecureCredentialVault
    private val connectionUuid = UUID.randomUUID().toString()

    @Before fun setup() {
        vault = SecureCredentialVault(ApplicationProvider.getApplicationContext())
        vault.remove(connectionUuid)
    }

    @After fun teardown() { vault.remove(connectionUuid) }

    @Test fun credentialsRoundTripThroughKeystoreEnvelope() {
        val credentials = ProviderCredentials(SyncProvider.KOBO, username = "collector", password = "synthetic-password")
        vault.put(connectionUuid, credentials)
        assertEquals(credentials, vault.get(connectionUuid))
        vault.remove(connectionUuid)
        assertNull(vault.get(connectionUuid))
    }
}

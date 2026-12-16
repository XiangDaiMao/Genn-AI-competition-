package com.luma.local.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.domain.*
import com.luma.local.ui.components.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudInputTest {
    @get:Rule val ui=createComposeRule()
    private var cloud by mutableStateOf(CloudSettings(provider=CloudProviderKind.CUSTOM,baseUrl="https://example.test/v1",model="model"))
    private var lastKey=""
    private fun scene() {
        ui.setContent {MaterialTheme {LiquidGlassScene(light=true) {
            Canvas(Modifier.fillMaxSize().glassPageSource()){drawRect(Color.White)}
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                CloudModelSection(cloud,onEnabled={},onProvider={cloud=CloudSettings(provider=it)},
                    onBaseUrl={},onApiKey={lastKey=it},onModel={},onFreshChat={})
            }
        }}}
    }
    @Test fun stalePersistenceAcknowledgementDoesNotRemoveTypedKeyCharacters() {
        scene()
        ui.onNodeWithText("API 密钥").performScrollTo().performTextInput("ark-alpha")
        ui.runOnIdle {cloud=cloud.copy(apiKey="a")}
        ui.onNodeWithText("API 密钥").performTextInput("-beta")
        ui.runOnIdle {assertEquals("ark-alpha-beta",lastKey)}
    }
    @Test fun changingProviderClearsThePreviousProvidersInputDraft() {
        scene()
        ui.onNodeWithText("API 密钥").performScrollTo().performTextInput("old-key")
        ui.runOnIdle {cloud=CloudSettings(provider=CloudProviderKind.ARK_AGENT_PLAN)}
        ui.onNodeWithText("API 密钥").performScrollTo().performTextInput("new-key")
        ui.runOnIdle {assertEquals("new-key",lastKey)}
    }
}

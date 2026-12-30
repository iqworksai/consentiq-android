package ai.iqworks.consentiq.example

import ai.iqworks.consentiq.ConsentIQ
import ai.iqworks.consentiq.compose.ConsentGate
import ai.iqworks.consentiq.compose.ConsentSheet
import ai.iqworks.consentiq.compose.PageConsentForm
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var showPageConsent by remember { mutableStateOf(false) }
                    if (showPageConsent) {
                        PageConsentScreen(onClose = { showPageConsent = false })
                    } else {
                        ExampleScreen(onOpenPageConsent = { showPageConsent = true })
                        ConsentSheet()
                    }
                }
            }
        }
    }
}

// A consent page on an Android property, with embedded delivery switched on.
private const val PAGE_CONSENT_TOKEN = "YOUR_CONSENT_PAGE_TOKEN"

@Composable
private fun ExampleScreen(onOpenPageConsent: () -> Unit) {
    val state by ConsentIQ.state.collectAsStateWithLifecycle()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = "ConsentIQ Example", style = MaterialTheme.typography.headlineSmall)
        Text(
            text =
                when {
                    state.isLoading -> "Loading configuration"
                    state.config == null -> "Configuration unavailable"
                    else -> "Regulation: ${state.regulation ?: "none"}  Language: ${state.language}"
                },
            style = MaterialTheme.typography.bodyMedium,
        )

        HorizontalDivider()

        state.consent.forEach { (category, granted) ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(category)
                Text(if (granted) "granted" else "denied")
            }
        }

        HorizontalDivider()

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { ConsentIQ.showSheet() }) { Text("Preferences") }
            OutlinedButton(onClick = { ConsentIQ.resetConsent() }) { Text("Reset") }
        }

        OutlinedButton(onClick = onOpenPageConsent) { Text("Page consent form") }

        Spacer(Modifier.height(8.dp))

        ConsentGate(
            category = "analytics",
            placeholder = { Text("Waiting for consent state") },
        ) {
            Text("Analytics is enabled for this visitor.")
        }
    }
}

@Composable
private fun PageConsentScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var status by remember { mutableStateOf<String?>(null) }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState()),
    ) {
        TextButton(onClick = onClose, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Back") }
        PageConsentForm(
            token = PAGE_CONSENT_TOKEN,
            onRecorded = { status = "Recorded consent ${it.consentId}" },
            onError = { status = "Error: ${it.code}" },
        )
        status?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 24.dp))
        }
    }
}

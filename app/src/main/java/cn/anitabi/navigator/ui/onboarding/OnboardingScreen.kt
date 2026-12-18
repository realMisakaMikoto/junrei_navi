package cn.anitabi.navigator.ui.onboarding

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.R
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.WelcomeCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.riseIn

private val LocationPermissions = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/**
 * First run is one screen. Location is optional: whatever the user answers, the app opens.
 * Notifications, the overlay, background running and the AMap policy are asked for later,
 * when the feature that needs them is used.
 */
@Composable
fun OnboardingRoute(
    settingsStore: AppSettingsStore,
    onComplete: () -> Unit,
) {
    val context = LocalContext.current
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    val finish: () -> Unit = {
        runCatching { settingsStore.markOnboardingComplete() }
            .onSuccess { onComplete() }
            .onFailure { saveFailed = true }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { finish() }

    WelcomeScreen(
        saveFailed = saveFailed,
        onAllow = {
            saveFailed = false
            if (AndroidLocationProvider.hasLocationPermission(context)) {
                finish()
            } else if (runCatching { permissionLauncher.launch(LocationPermissions) }.isFailure) {
                finish()
            }
        },
        onSkip = {
            saveFailed = false
            finish()
        },
    )
}

@Composable
internal fun WelcomeScreen(saveFailed: Boolean, onAllow: () -> Unit, onSkip: () -> Unit) {
    val c = LocalAppColors.current
    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface)) {
        val screenHeight = maxHeight
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .heightIn(min = screenHeight)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = Space.xxl, vertical = Space.l),
            ) {
                Text(WelcomeCopy.LABEL, style = MaterialTheme.typography.labelLarge, color = c.inkMuted, modifier = Modifier.riseIn(0))
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(vertical = Space.xxl),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.anitabi_brand_mark),
                        contentDescription = null,
                        modifier = Modifier.size(132.dp).riseIn(1),
                    )
                }
                Text(
                    WelcomeCopy.TITLE,
                    style = MaterialTheme.typography.headlineLarge,
                    color = c.ink,
                    modifier = Modifier.riseIn(2).semantics { heading() },
                )
                Text(
                    WelcomeCopy.BODY,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.inkMuted,
                    modifier = Modifier.riseIn(3).padding(top = Space.s),
                )
                if (saveFailed) Notice(WelcomeCopy.SAVE_FAILED, Modifier.padding(top = Space.m), warning = true)
                Spacer(Modifier.height(Space.xxl))
                InkButton(WelcomeCopy.ALLOW, onAllow, Modifier.riseIn(4).fillMaxWidth().testTag(TestTags.ONBOARDING_START))
                TextAction(
                    WelcomeCopy.SKIP,
                    onSkip,
                    Modifier.riseIn(5).fillMaxWidth().padding(top = Space.s).testTag(TestTags.ONBOARDING_SKIP),
                )
            }
        }
    }
}

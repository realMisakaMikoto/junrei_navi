package cn.anitabi.navigator.ui.onboarding

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.R
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.WelcomeCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.riseIn

private val LocationPermissions = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

private val MARK_SIZE = 132.dp

/** A mark squeezed below this is only a dot, so it is left out. */
private val SMALLEST_MARK = 56.dp

/** A window lower than this has no room for the mark above the words. */
private val LOW_WINDOW = 480.dp

/** The mark and the words side by side need this much, and look lost in more than the second. */
private val SIDE_BY_SIDE_MIN_WIDTH = 560.dp
private val SIDE_BY_SIDE_MAX_WIDTH = 840.dp
private val WORDS_MAX_WIDTH = 480.dp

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
    val finish: () -> Unit = {
        // A phone without room to keep this shows the screen once more the next time, nothing worse.
        settingsStore.markOnboardingComplete()
        onComplete()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { finish() }

    WelcomeScreen(
        onAllow = {
            if (AndroidLocationProvider.hasLocationPermission(context)) {
                finish()
            } else if (runCatching { permissionLauncher.launch(LocationPermissions) }.isFailure) {
                finish()
            }
        },
        onSkip = finish,
    )
}

/**
 * The name of the app, what it is for and the two ways in. The mark stands above the words, or
 * beside them in a window too low for that; the words and the ways in come first where it is tight.
 */
@Composable
internal fun WelcomeScreen(onAllow: () -> Unit, onSkip: () -> Unit) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(LocalAppColors.current.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        val isMarkBeside = isMarkBeside(maxWidth, maxHeight)
        val page = Modifier
            .fillMaxWidth()
            .heightIn(min = maxHeight)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xxl, vertical = Space.l)
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            if (isMarkBeside) MarkBeside(onAllow, onSkip, page) else MarkAbove(onAllow, onSkip, page)
        }
    }
}

internal fun isMarkBeside(width: Dp, height: Dp): Boolean = height < LOW_WINDOW && width >= SIDE_BY_SIDE_MIN_WIDTH

@Composable
private fun MarkAbove(onAllow: () -> Unit, onSkip: () -> Unit, modifier: Modifier) {
    Column(Modifier.widthIn(max = WORDS_MAX_WIDTH).then(modifier)) {
        Label()
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().padding(top = Space.s, bottom = Space.xxl),
            contentAlignment = Alignment.Center,
        ) { if (maxHeight >= SMALLEST_MARK) Mark() }
        Words(onAllow, onSkip)
    }
}

@Composable
private fun MarkBeside(onAllow: () -> Unit, onSkip: () -> Unit, modifier: Modifier) {
    Row(
        Modifier.widthIn(max = SIDE_BY_SIDE_MAX_WIDTH).then(modifier),
        horizontalArrangement = Arrangement.spacedBy(Space.xxl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Mark() }
        Column(Modifier.weight(1f)) {
            Label()
            Words(onAllow, onSkip)
        }
    }
}

@Composable
private fun Label() {
    Text(
        WelcomeCopy.LABEL,
        style = MaterialTheme.typography.labelLarge,
        color = LocalAppColors.current.inkMuted,
        modifier = Modifier.riseIn(0).padding(bottom = Space.l),
    )
}

@Composable
private fun Mark() {
    Image(
        painter = painterResource(R.drawable.anitabi_brand_mark),
        contentDescription = null,
        modifier = Modifier.size(MARK_SIZE).riseIn(1),
    )
}

@Composable
private fun Words(onAllow: () -> Unit, onSkip: () -> Unit) {
    val c = LocalAppColors.current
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
    Spacer(Modifier.height(Space.xxl))
    InkButton(WelcomeCopy.ALLOW, onAllow, Modifier.riseIn(4).fillMaxWidth().testTag(TestTags.ONBOARDING_START))
    TextAction(
        WelcomeCopy.SKIP,
        onSkip,
        Modifier.riseIn(5).fillMaxWidth().padding(top = Space.s).testTag(TestTags.ONBOARDING_SKIP),
    )
}

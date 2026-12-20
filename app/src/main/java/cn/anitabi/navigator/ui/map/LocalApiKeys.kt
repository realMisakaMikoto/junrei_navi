package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private object NoApiKeys : ApiKeys {
    override val keys: StateFlow<Map<KeyService, ApiKey>> = MutableStateFlow(emptyMap())
}

/** The user's keys, for the maps. Every map takes its token from here, so a new one reaches all of them. */
internal val LocalApiKeys = staticCompositionLocalOf<ApiKeys> { NoApiKeys }

/** The keys as they change; null until they have been read, which the Keystore takes a moment for. */
@Composable
internal fun ApiKeys.collectKeys(): State<Map<KeyService, ApiKey>?> = produceState(null, this) {
    withContext(Dispatchers.IO) { keys }.collect { value = it }
}

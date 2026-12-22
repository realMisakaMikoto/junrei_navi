package android.os

/**
 * Compose writes its steps to the system trace, which the stubs that unit tests run on refuse to
 * take. This one takes them and does nothing, so that a test can run composables and their effects.
 */
@Suppress("UNUSED_PARAMETER", "unused")
object Trace {
    @JvmStatic fun isEnabled(): Boolean = false
    @JvmStatic fun beginSection(sectionName: String) = Unit
    @JvmStatic fun endSection() = Unit
}

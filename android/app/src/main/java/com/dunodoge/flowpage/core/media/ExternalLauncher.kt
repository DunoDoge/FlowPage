package com.dunodoge.flowpage.core.media

/**
 * Narrow platform-side launcher port (task 8.2). Abstracting the actual Intent / Custom Tabs delivery
 * keeps [DefaultExternalContentNavigator] pure and JVM-testable; the production implementation uses the
 * Android framework, a fake drives every branch in tests.
 */
interface ExternalLauncher {

    /** Tries to open [url] in a Custom Tabs capable browser; false when none is available/launched. */
    fun launchCustomTab(url: String): Boolean

    /** Tries to open [url] in the plain system web handler; false when nothing can handle it. */
    fun launchSystemWeb(url: String): Boolean
}
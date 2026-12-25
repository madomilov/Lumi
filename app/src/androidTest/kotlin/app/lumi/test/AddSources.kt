package app.lumi.test

import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.lumi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Not a test: adds the test sources to the app itself, to try things by hand. Only runs with "-e fill yes". */
class AddSources {
    @Test fun add() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fill") == "yes")
        val here = InstrumentationRegistry.getInstrumentation()
        val sources = here.targetContext.lumi.sources
        sources.plugins.filterNotNull().first()
        listOf("lib14-debug.apk", "lib16-debug.apk").forEach { sources.add(sources.inspect(here.context.assets.open(it))) }
    }
}

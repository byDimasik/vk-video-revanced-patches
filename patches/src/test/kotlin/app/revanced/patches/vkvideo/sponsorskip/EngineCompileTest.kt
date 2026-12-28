package app.revanced.patches.vkvideo.sponsorskip

import com.android.tools.smali.smali.SmaliTestUtils
import org.junit.jupiter.api.Test

class EngineCompileTest {
    @Test
    fun `engine compiles`() {
        val source = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        try {
            SmaliTestUtils.compileSmali(source)
        } catch (e: Throwable) {
            var t: Throwable? = e
            while (t != null) {
                println("CAUSE: ${t.javaClass.simpleName}: ${t.message}")
                t = t.cause
            }
            throw e
        }
    }
}

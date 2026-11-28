package uk.co.pstesting.tracker

import android.content.res.Configuration
import androidx.lifecycle.ViewModelProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertSame
import kotlin.test.assertNotSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MainActivityTest {
    @Test fun `connection viewmodel survives an actual activity configuration change`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val originalActivity = controller.get()
            val original = ViewModelProvider(originalActivity)[ConnectionViewModel::class.java]
            val config = Configuration(controller.get().resources.configuration).apply { orientation = Configuration.ORIENTATION_LANDSCAPE }
            controller.configurationChange(config)
            val current = ViewModelProvider(controller.get())[ConnectionViewModel::class.java]
            assertNotSame(originalActivity, controller.get())
            assertSame(original, current)
        } finally { controller.pause().stop().destroy() }
    }
}

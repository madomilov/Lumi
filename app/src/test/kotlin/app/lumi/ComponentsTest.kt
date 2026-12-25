package app.lumi

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.lumi.ui.components.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREEN, sdk = [36], application = android.app.Application::class)
class ComponentsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun day() = rule.screenshot("components-day") { Sampler() }
    @Test fun night() = rule.screenshot("components-night", night = true) { Sampler() }

    @Composable
    private fun Sampler() = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PageTop("Downloads") { BoxButton(Icons.Settings, "Settings", {}) }
        Row(Modifier.padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SlantButton("Continue", {}, icon = Icons.Play)
            SlantButton("Check now", {}, kind = ButtonKind.Soft, compact = true, icon = Icons.Refresh)
        }
        Row(Modifier.padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SlantButton("Remove", {}, kind = ButtonKind.Danger)
            SpeechBubble("3 new")
            NewTag()
        }
        Row(Modifier.padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("All sources", {}, selected = true)
            Chip("Paper Lantern", {})
            Icon(Icons.Pin); Icon(Icons.Bell, on = true)
        }
        SectionTitle("New-chapter alerts")
        SwitchRow("Only over Wi-Fi", "Saves mobile data", true, {})
        SwitchRow("Alerts", null, false, {})
        Hairline()
        Segments(listOf(1 to "Day", 2 to "Night", 3 to "Match phone"), 2, {}, Modifier.padding(horizontal = 18.dp))
        SlantSlider(60f, 0f..100f, {}, "Brightness", Modifier.padding(horizontal = 18.dp))
        Notice("Nine Rivers is switched off.", Modifier.padding(18.dp), "Switch on")
    }
}

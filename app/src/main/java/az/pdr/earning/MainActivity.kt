package az.pdr.earning

import android.content.ClipData
import android.content.ClipboardManager
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.concurrent.thread

data class Screen(
    val print: Print? = null,
    val name: String = "…",
    val atWork: Boolean = false,
    val works: Int = 0,
    val exempt: Boolean = false,
    val log: String = ""
)

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf(Screen())
    private var importing by mutableStateOf(false)

    private fun refresh() {
        thread {
            Probe.check(this, "فتح")
            val p = Probe.read(this)
            val name = if (p == null) NO_NAME else Probe.ssid()
            val next = Screen(
                print = p,
                name = name,
                atWork = Probe.isWork(this, name, p),
                works = Probe.count(this),
                exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
                log = Probe.log(this)
            )
            runOnUiThread { screen = next }
        }
    }

    override fun onResume() {
        super.onResume()
        WatchService.start(this, "فتح")
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Scaffold { insets ->
                        if (importing) ImportScreen(Modifier.padding(insets)) { importing = false }
                        else Diagnostics(Modifier.padding(insets))
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Diagnostics(modifier: Modifier) {
        val s = screen
        val wide = Modifier.fillMaxWidth()
        val ltr = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)
        Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("تشخيص الواي فاي · ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
            Button(onClick = { importing = true }, modifier = wide) { Text("استيراد") }
            Text(
                when {
                    s.print == null -> "لا يوجد واي فاي"
                    s.atWork -> "أنت على شبكة العمل"
                    else -> "هذه ليست شبكة عمل محفوظة"
                },
                style = MaterialTheme.typography.titleMedium
            )
            Text("الاسم (root): ${s.name}")
            s.print?.let { Text(it.save(), style = ltr, modifier = wide) }
            Button(
                onClick = { s.print?.let { Probe.addWork(this@MainActivity, s.name, it); WatchService.start(this@MainActivity, "فتح"); refresh() } },
                enabled = s.print != null && !s.atWork,
                modifier = wide
            ) { Text("هذه شبكة العمل") }
            Text("شبكات العمل المحفوظة: ${s.works}")
            OutlinedButton(
                onClick = { Probe.forgetWorks(this@MainActivity); WatchService.start(this@MainActivity, "فتح"); refresh() },
                enabled = s.works > 0,
                modifier = wide
            ) { Text("نسيان شبكات العمل") }
            Text(if (s.exempt) "البطارية: التطبيق مستثنى" else "البطارية: التطبيق غير مستثنى")
            if (!s.exempt) OutlinedButton(
                onClick = {
                    startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                    )
                },
                modifier = wide
            ) { Text("استثناء من توفير البطارية") }
            OutlinedButton(
                onClick = {
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("log", s.log))
                },
                enabled = s.log.isNotEmpty(),
                modifier = wide
            ) { Text("نسخ السجل") }
            Text(s.log.ifEmpty { "السجل فارغ. يُكتب فيه كل تغير في الشبكة." }, style = ltr, modifier = wide)
        }
    }
}

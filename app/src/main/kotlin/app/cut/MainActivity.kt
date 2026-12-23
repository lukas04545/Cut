package app.cut

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.cut.ui.CutTheme
import app.cut.ui.EditorScreen
import app.cut.ui.HomeScreen
import app.cut.ui.ProjectScreen
import app.cut.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent { CutTheme { Screens() } }
    }

    /** Asked when the first long job starts, which is when a progress notification makes sense. */
    fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun Screens() {
    val nav = rememberNavController()
    val back: () -> Unit = { nav.popBackStack() }
    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(openProject = { nav.navigate("project/$it") }, openSettings = { nav.navigate("settings") })
        }
        composable("project/{id}") { entry ->
            val id = entry.arguments!!.getString("id")!!
            ProjectScreen(id, back, openClip = { nav.navigate("project/$id/clip/$it") }, openSettings = { nav.navigate("settings") })
        }
        composable("project/{id}/clip/{clip}") { entry ->
            EditorScreen(entry.arguments!!.getString("id")!!, entry.arguments!!.getString("clip")!!, back)
        }
        composable("settings") { SettingsScreen(back) }
    }
}

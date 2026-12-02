package dev.mb26.kurir.companion

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Colours of the Home Assistant Companion app (dark theme). */
private val HaBlue = Color(0xFF03A9F4)
private val HaGreen = Color(0xFF4CAF50)
private val HaOrange = Color(0xFFFF9800)
private val HaRed = Color(0xFFF44336)

private val HaDark = darkColorScheme(
    primary = HaBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0B3A52),
    onPrimaryContainer = Color(0xFFCDEBFA),
    secondary = Color(0xFF4FC3F7),
    secondaryContainer = Color(0xFF16323F),
    onSecondaryContainer = Color(0xFFD6EEF9),
    background = Color(0xFF111111),
    onBackground = Color(0xFFE1E1E1),
    surface = Color(0xFF111111),
    onSurface = Color(0xFFE1E1E1),
    surfaceVariant = Color(0xFF1C1C1C),
    onSurfaceVariant = Color(0xFFA6A6A6),
    surfaceContainer = Color(0xFF1C1C1C),
    surfaceContainerHigh = Color(0xFF242424),
    outline = Color(0xFF3B3B3B),
    outlineVariant = Color(0xFF2C2C2C),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF111111.toInt()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        CompanionService.start(this)
        setContent {
            MaterialTheme(colorScheme = HaDark) {
                CompanionScreen()
            }
        }
    }
}

private fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

private fun openSettings(ctx: Context, i: Intent) {
    try {
        ctx.startActivity(i)
    } catch (e: Exception) {
        toast(ctx, "Not available on this device")
    }
}

private fun notificationAccess(ctx: Context): Boolean {
    val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
    return flat.contains(ComponentName(ctx, ShopNotificationListener::class.java).flattenToString())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompanionScreen() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            tick++
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.kurir_logo),
                            contentDescription = null,
                            modifier = Modifier.size(40.dp).clip(CircleShape),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Kurir Companion", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "v${BuildConfig.VERSION_NAME} · Shopee & Lazada for Home Assistant",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item { OverviewCard(tick) }
                item { ActionsCard() }
                item { UpdateCard(tick) }
                item { PermissionsCard(tick) }
                item { ConnectionCard() }
                item { BehaviourCard() }
                item { LogCard(tick) }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { content() }
        }
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    ok: Boolean? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = if (onClick != null) Modifier.clickable { onClick() } else Modifier,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
            }
        },
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = subtitle?.let {
            { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        },
        trailingContent = trailing ?: when {
            ok != null -> {
                {
                    Icon(
                        if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                        contentDescription = null,
                        tint = if (ok) HaGreen else HaOrange,
                    )
                }
            }
            onClick != null -> {
                { Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            else -> null
        },
    )
}

@Composable
private fun OverviewCard(tick: Int) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val t = tick
    val svc = CompanionService.instance
    val ws = svc?.socketState ?: "stopped"
    val acc = ShopAccessibilityService.instance != null
    val notif = notificationAccess(ctx)
    val busy = SyncRunner.current
    val (color, headline, sub) = when {
        svc == null -> Triple(HaRed, "Service stopped", "Open the app once or restart the tablet")
        ws != "connected" -> Triple(HaOrange, "Home Assistant: $ws", Prefs.haUrl)
        !acc || !notif -> Triple(HaOrange, "Permissions missing", "See Permissions below")
        busy.isNotEmpty() -> Triple(HaBlue, "Reading $busy …", "Please leave the tablet alone for a moment")
        else -> Triple(HaGreen, "Connected", "${Prefs.haUrl} · sensor.kurir_companion_${Prefs.deviceName}")
    }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (color == HaGreen) Icons.Filled.CheckCircle else if (color == HaBlue) Icons.Filled.Refresh else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(vertical = 6.dp)) {
            SettingRow(Icons.Filled.ShoppingCart, "Shopee", Prefs.lastShopee.ifEmpty { "No sync yet" })
            SettingRow(Icons.Filled.ShoppingCart, "Lazada", Prefs.lastLazada.ifEmpty { "No sync yet" })
            SettingRow(Icons.Filled.Send, "Waiting to send", "${Ha.queueSize()} event(s)")
        }
    }
}

@Composable
private fun ActionsCard() {
    val ctx = LocalContext.current
    SectionCard("Sync") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { SyncRunner.request(ctx, Prefs.SHOPEE, "manual", force = true) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = HaBlue),
            ) { Text("Shopee") }
            Button(
                onClick = { SyncRunner.request(ctx, Prefs.LAZADA, "manual", force = true) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = HaBlue),
            ) { Text("Lazada") }
            OutlinedButton(
                onClick = {
                    Ha.fireEvent("kurir_companion_test", JSONObject().put("message", "hello from the tablet"))
                    toast(ctx, "Test event queued")
                },
                modifier = Modifier.weight(1f),
            ) { Text("Test event") }
        }
    }
}

@Composable
private fun UpdateCard(tick: Int) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val t = tick
    val avail = Updater.available
    val sub = when {
        Updater.state.isNotEmpty() -> Updater.state
        avail -> "Version ${Updater.latest} is ready to install"
        Updater.latest.isNotEmpty() -> "Up to date (v${BuildConfig.VERSION_NAME})"
        else -> "Checks GitHub every 6 hours"
    }
    SectionCard("App update") {
        SettingRow(Icons.Filled.Refresh, if (avail) "Update to v${Updater.latest}" else "Kurir Companion v${BuildConfig.VERSION_NAME}", sub,
            trailing = {
                if (avail) {
                    Button(
                        onClick = {
                            if (!ctx.packageManager.canRequestPackageInstalls()) {
                                toast(ctx, "Allow Kurir Companion to install updates, then tap Install again")
                                openSettings(
                                    ctx,
                                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")),
                                )
                            } else {
                                Updater.install(ctx)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = HaBlue),
                    ) { Text("Install") }
                } else {
                    OutlinedButton(onClick = { Updater.check(ctx, manual = true) }) { Text("Check") }
                }
            })
    }
}

@Composable
private fun PermissionsCard(tick: Int) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val t = tick
    val pm = ctx.getSystemService(PowerManager::class.java)
    val pkgUri = Uri.parse("package:${ctx.packageName}")
    SectionCard("Permissions") {
        SettingRow(Icons.Filled.Person, "Accessibility", "Reads order and tracking screens",
            ok = ShopAccessibilityService.instance != null,
            onClick = { openSettings(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        SettingRow(Icons.Filled.Notifications, "Notification access", "Forwards Shopee and Lazada pushes",
            ok = notificationAccess(ctx),
            onClick = { openSettings(ctx, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        SettingRow(Icons.Filled.Star, "Battery unrestricted", "Keeps the connection alive",
            ok = pm.isIgnoringBatteryOptimizations(ctx.packageName),
            onClick = { openSettings(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)) })
        SettingRow(Icons.Filled.LocationOn, "Display over other apps", "Lets the app wake the screen",
            ok = Settings.canDrawOverlays(ctx),
            onClick = { openSettings(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)) })
        SettingRow(Icons.Filled.Lock, "App info", "⋮ → Allow restricted settings (needed once for installed APKs)",
            onClick = { openSettings(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)) })
    }
}

@Composable
private fun ConnectionCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Prefs.haUrl) }
    var token by remember { mutableStateOf(Prefs.token) }
    var device by remember { mutableStateOf(Prefs.deviceName) }
    var result by remember { mutableStateOf("") }
    fun save() {
        Prefs.haUrl = url
        Prefs.token = token
        Prefs.deviceName = device
        device = Prefs.deviceName
        val svc = CompanionService.instance
        if (svc != null) svc.reconfigure() else CompanionService.start(ctx)
    }
    SectionCard("Home Assistant") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = url, onValueChange = { url = it }, singleLine = true,
                label = { Text("Home Assistant URL") },
                leadingIcon = { Icon(Icons.Filled.Home, null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it }, singleLine = true,
                label = { Text("Long-lived access token") },
                leadingIcon = { Icon(Icons.Filled.Lock, null) },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = device, onValueChange = { device = it }, singleLine = true,
                label = { Text("Device name") },
                supportingText = { Text("Sensor: sensor.kurir_companion_$device") },
                leadingIcon = { Icon(Icons.Filled.Settings, null) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { save(); toast(ctx, "Saved") },
                    colors = ButtonDefaults.buttonColors(containerColor = HaBlue),
                ) { Text("Save & connect") }
                FilledTonalButton(onClick = {
                    save()
                    result = "Testing …"
                    scope.launch { result = withContext(Dispatchers.IO) { Ha.test() } }
                }) { Text("Test connection") }
            }
            if (result.isNotEmpty()) {
                Text(result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BehaviourCard() {
    var passive by remember { mutableStateOf(Prefs.passiveCapture) }
    var details by remember { mutableStateOf(Prefs.readDetails) }
    var awake by remember { mutableStateOf(Prefs.keepAwake) }
    var maxOrders by remember { mutableStateOf(Prefs.maxDetailOrders.toString()) }
    var auto by remember { mutableStateOf(Prefs.autoSyncMinutes.toString()) }
    val sw = SwitchDefaults.colors(checkedTrackColor = HaBlue, checkedThumbColor = Color.White)
    SectionCard("Behaviour") {
        SettingRow(Icons.Filled.List, "Open every order", "Reads order and tracking pages, courier map on Shopee",
            trailing = { Switch(details, { details = it; Prefs.readDetails = it }, colors = sw) })
        SettingRow(Icons.Filled.Info, "Send screens opened by hand", "Order and tracking screens you open yourself",
            trailing = { Switch(passive, { passive = it; Prefs.passiveCapture = it }, colors = sw) })
        SettingRow(Icons.Filled.PlayArrow, "Keep Wi-Fi and CPU awake while charging", "Faster answers on the charger, normal sleep on battery",
            trailing = {
                Switch(awake, {
                    awake = it
                    Prefs.keepAwake = it
                    CompanionService.instance?.reconfigure()
                }, colors = sw)
            })
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = maxOrders,
                onValueChange = { v -> maxOrders = v.filter { it.isDigit() }.take(2); maxOrders.toIntOrNull()?.let { Prefs.maxDetailOrders = it } },
                label = { Text("Orders per sync") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = auto,
                onValueChange = { v -> auto = v.filter { it.isDigit() }.take(4); Prefs.autoSyncMinutes = auto.toIntOrNull() ?: 0 },
                label = { Text("Own schedule (min)") },
                supportingText = { Text("0 = Home Assistant decides") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LogCard(tick: Int) {
    @Suppress("UNUSED_VARIABLE") val t = tick
    var open by remember { mutableStateOf(false) }
    SectionCard("Log") {
        SettingRow(
            Icons.Filled.List, "Activity", if (open) "Newest first" else "Tap to show",
            onClick = { open = !open },
            trailing = {
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
        val text = EventLog.text()
        Text(
            if (open) text else text.lineSequence().take(4).joinToString("\n"),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
        Spacer(Modifier.height(2.dp))
    }
}

package com.pbl.secureme

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import android.util.Base64
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.telephony.SmsManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.collections.joinToString
import kotlin.math.sqrt

// --- DATA & STORAGE ---
data class Contact(val name: String, val number: String)

fun saveContacts(context: Context, contacts: List<Contact>) {
    val prefs = context.getSharedPreferences("SecureMePrefs", Context.MODE_PRIVATE)
    val contactString = contacts.joinToString(";") { "${it.name},${it.number}" }
    prefs.edit().putString("contact_list", contactString).apply()
}

fun loadContacts(context: Context): List<Contact> {
    val prefs = context.getSharedPreferences("SecureMePrefs", Context.MODE_PRIVATE)
    val contactString = prefs.getString("contact_list", "") ?: ""
    if (contactString.isEmpty()) return emptyList()

    return contactString.split(";").mapNotNull {
        val parts = it.split(",")
        if (parts.size == 2) Contact(parts[0], parts[1]) else null
    }
}

// --- PIN STORAGE HELPERS ---
fun savePins(context: Context, safePin: String, coercionPin: String) {
    val prefs = context.getSharedPreferences("SecureMePrefs", Context.MODE_PRIVATE)
    prefs.edit()
        .putString("safe_pin", safePin)
        .putString("coercion_pin", coercionPin)
        .apply()
}

fun loadPins(context: Context): Pair<String, String> {
    val prefs = context.getSharedPreferences("SecureMePrefs", Context.MODE_PRIVATE)
    val safePin = prefs.getString("safe_pin", "1234") ?: "1234"
    val coercionPin = prefs.getString("coercion_pin", "9999") ?: "9999"
    return Pair(safePin, coercionPin)
}

// --- MAIN ACTIVITY & HARDWARE LOGIC ---
class MainActivity : FragmentActivity(), SensorEventListener {

    private var mediaPlayer: MediaPlayer? = null
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var lastShakeTime: Long = 0
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private val currentLocationState = mutableStateOf<Location?>(null)
    private var audioHelper: AudioClassificationHelper? = null

    private val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            val contacts = loadContacts(this)
            if (contacts.isNotEmpty()) sendSOS(contacts)
        } else {
            Toast.makeText(this, "Permissions are required for SOS.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        // Added POST_NOTIFICATIONS for the background service
        requestPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.SEND_SMS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS
            )
        )

        startLocationUpdates()

        setContent {
            MaterialTheme {
                var showFakeCall by remember { mutableStateOf(false) }

                // NEW: State variables to control our Custom PIN Pad
                var showPinPad by remember { mutableStateOf(false) }
                var pendingSuccessAction by remember { mutableStateOf({}) }

                // NEW: Our custom authentication interceptor
                val authenticateUser = { onSuccess: () -> Unit ->
                    pendingSuccessAction = onSuccess
                    showPinPad = true // Show our custom keypad instead of the system fingerprint!
                }

                val executor = ContextCompat.getMainExecutor(this@MainActivity)
                val systemBiometricAuth = { onSuccess: () -> Unit ->
                    val promptInfo = BiometricPrompt.PromptInfo.Builder()
                        .setTitle("Security Settings")
                        .setSubtitle("Verify identity to change PINs")
                        .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                        .build()

                    val biometricPrompt = BiometricPrompt(this@MainActivity, executor,
                        object : BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                super.onAuthenticationSucceeded(result)
                                onSuccess()
                            }
                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                Toast.makeText(applicationContext, "Authentication required.", Toast.LENGTH_SHORT).show()
                            }
                        })
                    biometricPrompt.authenticate(promptInfo)
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (showFakeCall) {
                        FakeCallScreen(onDismiss = { stopMedia(); showFakeCall = false })
                    } else {
                        MainContent(
                            location = currentLocationState.value,
                            onSendSOS = {
                                val contacts = loadContacts(this@MainActivity)
                                if (contacts.isNotEmpty()) checkAndSendSOS(contacts)
                            },
                            onTriggerFakeCall = { triggerFakeCall(); showFakeCall = true },
                            onToggleSiren = { isPlaying -> toggleSiren(isPlaying) },
                            onIndividualSMS = { number ->
                                val specificContact =
                                    loadContacts(this@MainActivity).find { it.number == number }
                                if (specificContact != null) {
                                    checkAndSendSOS(listOf(specificContact))
                                }
                            },
                            onRequireAuthentication = authenticateUser, // Passed to your dashboard!
                            onRequireSystemAuth = systemBiometricAuth    // Passes fingerprint to Settings
                        )
                    }

                    // NEW: The Keypad Overlay Overlay
                    if (showPinPad) {
                        CoercionPinPad(
                            onDismiss = { showPinPad = false },
                            onSuccess = {
                                showPinPad = false
                                pendingSuccessAction() // Safely disable alarms
                                Toast.makeText(
                                    this@MainActivity,
                                    "Alarms Disabled Safely",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onCoercion = {
                                showPinPad = false
                                pendingSuccessAction() // Visually turn off alarms to trick the attacker!

                                // Silently fire the Code Red in the background!
                                val contacts = loadContacts(this@MainActivity)
                                if (contacts.isNotEmpty()) sendCoercionAlert(contacts)
                            }
                        )
                    }
                }
            }
        }
    }

    // The Silent Coercion SMS Engine
    private fun sendCoercionAlert(contacts: List<Contact>) {
        val smsManager = getSystemService(SmsManager::class.java)

        lifecycleScope.launch(Dispatchers.IO) {
            contacts.forEach { contact ->
                // The Code Red Payload
                val message = "CODE RED ${contact.name}! I have been forced to disable my security alarm. Send help immediately! Live tracking: https://secureme-live.vercel.app"

                try {
                    smsManager.sendTextMessage(contact.number, null, message, null, null)
                    delay(1000) // Anti-spam delay
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            withContext(Dispatchers.Main) {
                // We purposefully DO NOT show a Toast here so the attacker doesn't see it!
            }
        }
    }
    private fun recordAndUploadEvidence() {
        val audioFile = File(externalCacheDir, "emergency_audio.mp4")

        val recorder = MediaRecorder().apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            // Use MPEG_4 and AAC so it plays easily on the web dashboard
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(audioFile.absolutePath)
        }

        try {
            recorder.prepare()
            recorder.start()
            Toast.makeText(this, "Stealth recording started...", Toast.LENGTH_SHORT).show()

            lifecycleScope.launch(Dispatchers.IO) {
                delay(10000) // 10 seconds of evidence
                recorder.stop()
                recorder.release()

                // HACK: Read the file and convert the actual audio into a giant string of text
                val bytes = audioFile.readBytes()
                val base64Audio = Base64.encodeToString(bytes, Base64.NO_WRAP)

                // Push the text string directly to the free Realtime Database!
                val dbRef = com.google.firebase.database.FirebaseDatabase.getInstance().getReference("EmergencyLocations/TestUser")
                dbRef.child("audioData").setValue(base64Audio)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    private fun startLocationUpdates() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return
        }

        // 1. Ignite the indestructible background service!
        val serviceIntent = Intent(this, LocationService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        // 2. Keep this local listener alive just to update your UI's Green Badge
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000).build()
        fusedLocationClient.requestLocationUpdates(locationRequest, object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                val location = locationResult.lastLocation
                if (location != null) {
                    currentLocationState.value = location
                }
            }
        }, Looper.getMainLooper())
    }

    fun startAiAudioDetection(viewModel: SecureMeViewModel) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }

        audioHelper = AudioClassificationHelper(this, object : AudioClassificationHelper.AudioClassificationListener {
            override fun onResult(label: String, score: Float) {
                val emergencySounds = listOf("Scream", "Glass", "Siren", "Emergency vehicle", "Gunshot")

                if (emergencySounds.any { label.contains(it, ignoreCase = true) }) {
                    runOnUiThread {
                        viewModel.triggerSos()
                        val contacts = loadContacts(this@MainActivity)
                        if (contacts.isNotEmpty()) checkAndSendSOS(contacts)
                    }
                }
            }
        })
        audioHelper?.startListening()
    }

    override fun onResume() {
        super.onResume()
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_ACCELEROMETER) {
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            val acceleration = sqrt((x * x + y * y + z * z).toDouble()) - SensorManager.GRAVITY_EARTH

            if (acceleration > 15.0) {
                val currentTime = System.currentTimeMillis()
                if (currentTime - lastShakeTime > 5000) {
                    lastShakeTime = currentTime
                    val contacts = loadContacts(this)
                    if (contacts.isNotEmpty()) {
                        checkAndSendSOS(contacts)
                        Toast.makeText(this, "Emergency Shake Detected! SOS Sent.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun toggleSiren(start: Boolean) {
        if (start) {
            stopMedia()
            mediaPlayer = MediaPlayer.create(this, R.raw.panic_siren)
            mediaPlayer?.isLooping = true
            mediaPlayer?.start()
        } else {
            stopMedia()
        }
    }

    private fun triggerFakeCall() {
        stopMedia()
        mediaPlayer = MediaPlayer.create(this, Settings.System.DEFAULT_RINGTONE_URI)
        mediaPlayer?.isLooping = true
        mediaPlayer?.start()
    }

    private fun stopMedia() {
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    private fun checkAndSendSOS(contacts: List<Contact>) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            sendSOS(contacts)
        } else {
            requestPermissionLauncher.launch(arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.ACCESS_FINE_LOCATION))
        }
    }

    // The Core Dynamic Routing Engine
    private fun sendSOS(contacts: List<Contact>) {
        recordAndUploadEvidence()
        val smsManager = getSystemService(SmsManager::class.java)

        // Launch a background coroutine to handle the SMS dispatch queue
        lifecycleScope.launch(Dispatchers.IO) {
            contacts.forEach { contact ->
                // 1. Dynamic Payload: Insert their specific name into the distress text
                val message = "EMERGENCY ${contact.name}! I need help. Track my live location here: https://secureme-dashboard.vercel.app/"

                try {
                    smsManager.sendTextMessage(contact.number, null, message, null, null)

                    // 2. Anti-Spam Routing: Wait 1 second before sending the next text
                    delay(1000)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // 3. Switch back to the main UI thread to confirm dispatch
            withContext(Dispatchers.Main) {
                Toast.makeText(this@MainActivity, "Dynamic SOS dispatched to ${contacts.size} contacts!", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

// --- APP NAVIGATION ---
@Composable
fun MainContent(
    location: Location?,
    onSendSOS: () -> Unit,
    onTriggerFakeCall: () -> Unit,
    onToggleSiren: (Boolean) -> Unit,
    onIndividualSMS: (String) -> Unit,
    onRequireAuthentication: (onSuccess: () -> Unit) -> Unit,
    onRequireSystemAuth: (onSuccess: () -> Unit) -> Unit      // NEW: The Fingerprint Scanner
) {
    var currentTab by remember { mutableIntStateOf(0) }
    val viewModel = remember { SecureMeViewModel() }
    val context = LocalContext.current

    // Start the AI in the background
    LaunchedEffect(Unit) {
        (context as? MainActivity)?.startAiAudioDetection(viewModel)
    }

    LaunchedEffect(location) {
        if (location != null) {
            viewModel.updateLocation(true, location.latitude, location.longitude)
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.Security, contentDescription = "Dashboard") }, label = { Text("Dashboard") }, colors = NavigationBarItemDefaults.colors(indicatorColor = Color(0xFFFFEBEE)))
                NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = { Icon(Icons.Default.PeopleOutline, contentDescription = "Contacts") }, label = { Text("Contacts") }, colors = NavigationBarItemDefaults.colors(indicatorColor = Color(0xFFFFEBEE)))
                NavigationBarItem(selected = currentTab == 2, onClick = { currentTab = 2 }, icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") }, label = { Text("Settings") }, colors = NavigationBarItemDefaults.colors(indicatorColor = Color(0xFFFFEBEE)))
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (currentTab) {
                0 -> DashboardScreen(
                    viewModel = viewModel,
                    onSendSOS = onSendSOS,
                    onTriggerFakeCall = onTriggerFakeCall,
                    onToggleSiren = onToggleSiren,
                    onRequireAuthentication = onRequireAuthentication
                )
                1 -> ContactsScreen(onIndividualSMS)
                2 -> SettingsScreen(onRequireSystemAuth = onRequireSystemAuth)
            }
        }
    }
}

// --- REMAINING SCREENS & COMPONENTS ---
@Composable
fun ContactsScreen(onIndividualSMS: (String) -> Unit) {
    val context = LocalContext.current
    var contactList by remember { mutableStateOf(loadContacts(context)) }
    var showAddDialog by remember { mutableStateOf(false) }
    val callPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (!isGranted) Toast.makeText(context, "Permission denied", Toast.LENGTH_SHORT).show()
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Trusted Circle", fontSize = 28.sp, fontWeight = FontWeight.Black, color = Color.DarkGray)
                Text("${contactList.size} Active members", fontSize = 14.sp, color = Color.Gray)
            }
            IconButton(onClick = { showAddDialog = true }, modifier = Modifier.background(Color(0xFFFFEBEE), CircleShape)) {
                Icon(Icons.Default.Add, contentDescription = "Add Contact", tint = Color(0xFFD32F2F))
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        if (contactList.isEmpty()) {
            EmptyState(Icons.Default.PeopleOutline, "No trusted members in your circle")
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(contactList.size) { index ->
                    val contact = contactList[index]
                    ContactListItem(contact = contact,
                        onCall = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                                context.startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:${contact.number}")))
                            } else callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                        },
                        onSms = { onIndividualSMS(contact.number) },
                        onDelete = {
                            contactList = contactList.filter { it.number != contact.number }
                            saveContacts(context, contactList)
                        }
                    )
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
        }
    }
    if (showAddDialog) {
        AddContactDialog(onDismiss = { showAddDialog = false }, onSave = { name, number ->
            contactList = contactList + Contact(name, number)
            saveContacts(context, contactList)
            showAddDialog = false
        })
    }
}

@Composable
// NEW: Accept the authentication function as a parameter
fun SettingsScreen(onRequireSystemAuth: (onSuccess: () -> Unit) -> Unit) {
    val context = LocalContext.current
    var pins by remember { mutableStateOf(loadPins(context)) }

    var shakeLevel by remember { mutableStateOf("High (Recommended)") }
    var showShakeDialog by remember { mutableStateOf(false) }

    var showPinDialog by remember { mutableStateOf(false) }
    var isEditingSafePin by remember { mutableStateOf(true) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Text("Preferences", fontSize = 28.sp, fontWeight = FontWeight.Black, color = Color.DarkGray)
        Spacer(modifier = Modifier.height(32.dp))

        SettingsGroup("Emergency System") {
            SettingsItem("Shake Sensitivity", shakeLevel, Icons.Default.Vibration) { showShakeDialog = true }
        }

        Spacer(modifier = Modifier.height(24.dp))

        SettingsGroup("Security Settings") {
            SettingsItem("Change Safe PIN", "****", Icons.Default.Lock) {
                // NEW: Demand fingerprint/device password BEFORE opening the menu!
                onRequireSystemAuth {
                    isEditingSafePin = true
                    showPinDialog = true
                }
            }
            SettingsItem("Change Coercion PIN", "****", Icons.Default.Warning) {
                // NEW: Demand fingerprint/device password BEFORE opening the menu!
                onRequireSystemAuth {
                    isEditingSafePin = false
                    showPinDialog = true
                }
            }
        }

        if (showShakeDialog) {
            AlertDialog(
                onDismissRequest = { showShakeDialog = false },
                title = { Text("Shake Sensitivity") },
                text = {
                    Column {
                        listOf("Low", "Medium", "High (Recommended)").forEach { level ->
                            TextButton(onClick = { shakeLevel = level; showShakeDialog = false }) { Text(level) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showShakeDialog = false }) { Text("Close") } }
            )
        }

        if (showPinDialog) {
            ChangePinDialog(
                isSafePin = isEditingSafePin,
                onDismiss = { showPinDialog = false },
                onSave = { newPin ->
                    val newSafe = if (isEditingSafePin) newPin else pins.first
                    val newCoercion = if (!isEditingSafePin) newPin else pins.second

                    savePins(context, newSafe, newCoercion)
                    pins = Pair(newSafe, newCoercion)
                    showPinDialog = false
                    Toast.makeText(context, "PIN Updated Successfully!", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
}

@Composable
fun ChangePinDialog(isSafePin: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var newPin by remember { mutableStateOf("") }
    val title = if (isSafePin) "Set Safe PIN" else "Set Coercion PIN"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text("Enter a new 4-digit security code.", color = Color.Gray, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 4) newPin = it },
                    label = { Text("4-Digit PIN") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (newPin.length == 4) onSave(newPin) else newPin = "" },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color.Gray) }
        }
    )
}

@Composable
fun FakeCallScreen(onDismiss: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2C3E50), Color.Black))), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.padding(top = 100.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(100.dp), tint = Color.White)
            Spacer(modifier = Modifier.height(48.dp))
            Text("SECURE LINE INCOMING", color = Color.Gray, fontSize = 12.sp, letterSpacing = 4.sp)
            Text("Dad", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Light)
            Spacer(modifier = Modifier.weight(1f))
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 100.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(80.dp).background(Color(0xFFD32F2F), CircleShape)) { Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White) }
                    Text("DECLINE", color = Color.White, modifier = Modifier.padding(top = 8.dp))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(80.dp).background(Color(0xFF4CAF50), CircleShape)) { Icon(Icons.Default.Call, contentDescription = "Accept", tint = Color.White) }
                    Text("ACCEPT", color = Color.White, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
fun ContactListItem(contact: Contact, onCall: () -> Unit, onSms: () -> Unit, onDelete: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(50.dp).background(Color(0xFFFFEBEE), CircleShape), contentAlignment = Alignment.Center) {
            Text(contact.name.take(1).uppercase(), fontSize = 20.sp, fontWeight = FontWeight.Black, color = Color(0xFFD32F2F))
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(contact.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(contact.number, color = Color.Gray, fontSize = 13.sp)
        }
        Row {
            IconButton(onClick = onCall) { Icon(Icons.Default.Call, contentDescription = "Call", tint = Color(0xFF4CAF50)) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFD32F2F)) }
        }
    }
}

@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(title.uppercase(), color = Color(0xFFD32F2F), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
        Spacer(modifier = Modifier.height(12.dp))
        content()
    }
}

@Composable
fun SettingsItem(title: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(44.dp).background(Color(0xFFF5F5F5), CircleShape), contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = Color.DarkGray) }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, color = Color.DarkGray)
            Text(value, fontSize = 13.sp, color = Color.Gray)
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.LightGray)
    }
}

@Composable
fun EmptyState(icon: ImageVector, message: String) {
    Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(80.dp), tint = Color.LightGray)
        Spacer(modifier = Modifier.height(16.dp))
        Text(message, color = Color.Gray, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun AddContactDialog(onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Add Emergency Contact") }, text = {
        Column {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(value = number, onValueChange = { number = it }, label = { Text("Phone Number") })
        }
    }, confirmButton = { Button(onClick = { if (name.isNotBlank() && number.isNotBlank()) onSave(name, number) }) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun CoercionPinPad(onDismiss: () -> Unit, onSuccess: () -> Unit, onCoercion: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    val context = LocalContext.current
    val (realPin, coercionPin) = remember { loadPins(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Security Override", fontWeight = FontWeight.Black) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Enter your 4-digit PIN to disable the SOS sequence.", color = Color.Gray, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 4) pin = it },
                    label = { Text("PIN") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (pin == realPin) onSuccess()
                    else if (pin == coercionPin) onCoercion()
                    else pin = "" // Clear the field if wrong
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
            ) { Text("Unlock") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color.Gray) }
        }
    )
}
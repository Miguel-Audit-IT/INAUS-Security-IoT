package com.example.iot

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import coil.compose.AsyncImage
import com.example.iot.ui.screens.LoginScreen
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

// ==========================================
// PALETA CROMÁTICA MAESTRA INAUS
// ==========================================
val NavyDeep = Color(0xFF071739)
val GoldData = Color(0xFFE3C39D)
val TechSlate = Color(0xFF4B6382)
val PaleHorizon = Color(0xFFCDD5DB)
val DangerRed = Color(0xFFB00020)
val StatusGreen = Color(0xFF4CAF50)

private const val TARGET_BT_NAME = "INAUS_LOTO_EDGE_01"
private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

// ==========================================
// ESTRUCTURA DE DATOS (SQLite v2 + EXIF)
// ==========================================
data class EventoAuditoria(
    val id: Int = 0,
    val hora: String,
    val mensaje: String,
    val esAlerta: Boolean,
    val sincronizado: Boolean = false,
    val fotoUri: String? = null,
    val metadatoCaptura: String = "Sin evidencia fotográfica"
)

fun obtenerHoraActual(): String {
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
}

fun crearUriParaFoto(context: Context): Uri {
    val file = File(context.cacheDir, "evidencia_loto_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

fun extraerMetadatosFoto(context: Context, uri: Uri): String {
    return try {
        val inputStream = context.contentResolver.openInputStream(uri)
        val exif = inputStream?.let { ExifInterface(it) }
        val fecha = exif?.getAttribute(ExifInterface.TAG_DATETIME) ?: obtenerHoraActual()
        val modelo = exif?.getAttribute(ExifInterface.TAG_MODEL) ?: Build.MODEL
        inputStream?.close()
        "EXIF: $fecha | Equipo: $modelo"
    } catch (e: Exception) {
        "EXIF: ${obtenerHoraActual()} | Equipo: ${Build.MODEL}"
    }
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            InausTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = NavyDeep) {
                    AppNavigation()
                }
            }
        }
    }
}

// ==========================================
// BASE DE DATOS LOCAL (SQLite v2 - Offline First)
// ==========================================
class InausDatabaseHelper(context: Context) : SQLiteOpenHelper(context, "InausLotoAudit.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        val crearTablaSQL = """
            CREATE TABLE auditoria_loto (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                hora TEXT NOT NULL,
                mensaje TEXT NOT NULL,
                es_alerta INTEGER NOT NULL,
                sincronizado INTEGER DEFAULT 0,
                foto_uri TEXT,
                metadato_captura TEXT
            )
        """.trimIndent()
        db.execSQL(crearTablaSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS auditoria_loto")
        onCreate(db)
    }

    fun insertarEvento(
        hora: String,
        mensaje: String,
        esAlerta: Boolean,
        fotoUri: String? = null,
        metadato: String = "N/A"
    ): Int {
        val valores = ContentValues().apply {
            put("hora", hora)
            put("mensaje", mensaje)
            put("es_alerta", if (esAlerta) 1 else 0)
            put("sincronizado", 0)
            put("foto_uri", fotoUri)
            put("metadato_captura", metadato)
        }
        return writableDatabase.insert("auditoria_loto", null, valores).toInt()
    }

    fun obtenerHistorial(): List<EventoAuditoria> {
        val lista = mutableListOf<EventoAuditoria>()
        val cursor = readableDatabase.rawQuery("SELECT * FROM auditoria_loto ORDER BY id DESC", null)
        if (cursor.moveToFirst()) {
            do {
                lista.add(
                    EventoAuditoria(
                        id = cursor.getInt(cursor.getColumnIndexOrThrow("id")),
                        hora = cursor.getString(cursor.getColumnIndexOrThrow("hora")),
                        mensaje = cursor.getString(cursor.getColumnIndexOrThrow("mensaje")),
                        esAlerta = cursor.getInt(cursor.getColumnIndexOrThrow("es_alerta")) == 1,
                        sincronizado = cursor.getInt(cursor.getColumnIndexOrThrow("sincronizado")) == 1,
                        fotoUri = cursor.getString(cursor.getColumnIndexOrThrow("foto_uri")),
                        metadatoCaptura = cursor.getString(cursor.getColumnIndexOrThrow("metadato_captura")) ?: "N/A"
                    )
                )
            } while (cursor.moveToNext())
        }
        cursor.close()
        return lista
    }

    fun marcarComoSincronizado(id: Int) {
        val valores = ContentValues().apply { put("sincronizado", 1) }
        writableDatabase.update("auditoria_loto", valores, "id=?", arrayOf(id.toString()))
    }
}

// ==========================================
// BIOMETRÍA ADAPTATIVA (Huella / PIN / Tablet Fallback)
// ==========================================
fun autenticarFirmaLoto(context: Context, onSuccess: (String) -> Unit, onError: (String) -> Unit) {
    val biometricManager = BiometricManager.from(context)
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    if (biometricManager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS) {
        val executor = ContextCompat.getMainExecutor(context)
        val biometricPrompt = BiometricPrompt(
            context as FragmentActivity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onError("Error: $errString")
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess("Firma Biometría/PIN OK")
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onError("Credencial no reconocida. Firma LOTO rechazada.")
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Firma Digital LOTO")
            .setSubtitle("Confirme su identidad para intervenir el equipo")
            .setAllowedAuthenticators(authenticators)
            .build()

        biometricPrompt.authenticate(promptInfo)
    } else {
        onSuccess("Firma Sesión Tablet (Sin Sensor)")
    }
}

// ==========================================
// ENRUTADOR PRINCIPAL (Estado Compartido + RBAC)
// ==========================================
@Composable
fun AppNavigation() {
    val navController = rememberNavController()
    val context = LocalContext.current

    val dbHelper = remember { InausDatabaseHelper(context) }
    val registroAuditoria = remember { mutableStateListOf<EventoAuditoria>() }

    var estadoSistemaGlobal by remember { mutableStateOf("PRODUCCIÓN") }
    var velocidadGlobal by remember { mutableIntStateOf(100) }
    var pirGlobal by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val historialGuardado = dbHelper.obtenerHistorial()
        registroAuditoria.clear()
        if (historialGuardado.isEmpty()) {
            val horaActual = obtenerHoraActual()
            val nuevoId = dbHelper.insertarEvento(horaActual, "Inicio de sistema INAUS e-LOTO v3.0.", false)
            registroAuditoria.add(EventoAuditoria(nuevoId, horaActual, "Inicio de sistema INAUS e-LOTO v3.0.", false, false))
        } else {
            registroAuditoria.addAll(historialGuardado)
        }
    }

    NavHost(navController = navController, startDestination = "login") {
        composable("login") {
            LoginScreen(
                onLoginSuccess = { rol, unidad ->
                    navController.navigate("dashboard/$rol/$unidad") {
                        popUpTo("login") { inclusive = true }
                    }
                }
            )
        }
        composable("dashboard/{rol}/{unidad}") { backStackEntry ->
            val rol = backStackEntry.arguments?.getString("rol") ?: "OPERADOR"
            val unidad = backStackEntry.arguments?.getString("unidad") ?: "Unidad Robótica Despegadora"
            InausDashboard(
                navController = navController,
                registroAuditoria = registroAuditoria,
                dbHelper = dbHelper,
                rolUsuario = rol,
                unidadActiva = unidad,
                estadoSistema = estadoSistemaGlobal,
                onEstadoSistemaChange = { estadoSistemaGlobal = it },
                velocidadEquipo = velocidadGlobal,
                onVelocidadChange = { velocidadGlobal = it },
                pirDetectado = pirGlobal,
                onPirChange = { pirGlobal = it }
            )
        }
        composable("auditoria/{rol}/{unidad}") { backStackEntry ->
            val rol = backStackEntry.arguments?.getString("rol") ?: "OPERADOR"
            val unidad = backStackEntry.arguments?.getString("unidad") ?: "Unidad Robótica Despegadora"
            AuditoriaScreen(navController, registroAuditoria, dbHelper, rol, unidad)
        }
    }
}

// ==========================================
// DASHBOARD CORPORATIVO INAUS (Auto-BT + Cámara + RBAC)
// ==========================================
@SuppressLint("MissingPermission")
@Composable
fun InausDashboard(
    navController: NavHostController,
    registroAuditoria: SnapshotStateList<EventoAuditoria>,
    dbHelper: InausDatabaseHelper,
    rolUsuario: String,
    unidadActiva: String,
    estadoSistema: String,
    onEstadoSistemaChange: (String) -> Unit,
    velocidadEquipo: Int,
    onVelocidadChange: (Int) -> Unit,
    pirDetectado: Int,
    onPirChange: (Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Estado Bluetooth SPP (ESP32)
    var bluetoothSocket by remember { mutableStateOf<BluetoothSocket?>(null) }
    var estadoBluetooth by remember { mutableStateOf("Conectando...") }
    var conectado by remember { mutableStateOf(false) }
    var listaDispositivos by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var mostrarSelectorBT by remember { mutableStateOf(false) }
    var listenerJob by remember { mutableStateOf<Job?>(null) }

    // Estados LOTO (Check Bloqueo + Check Liberación + Cámara + Errores)
    var checkEnergiaCero by remember { mutableStateOf(false) }
    var checkLiberacionSegura by remember { mutableStateOf(false) }
    var accionFotoPendiente by remember { mutableStateOf("BLOQUEO") }
    var uriFotoPendiente by remember { mutableStateOf<Uri?>(null) }
    var mensajeError by remember { mutableStateOf("") }

    fun registrarEventoSeguro(mensaje: String, esAlerta: Boolean, fotoUri: String? = null, metadato: String = "N/A") {
        val hora = obtenerHoraActual()
        val nuevoId = dbHelper.insertarEvento(hora, mensaje, esAlerta, fotoUri, metadato)
        registroAuditoria.add(0, EventoAuditoria(nuevoId, hora, mensaje, esAlerta, false, fotoUri, metadato))
    }

    fun cerrarConexionBluetooth() {
        listenerJob?.cancel()
        listenerJob = null
        try {
            bluetoothSocket?.close()
        } catch (_: Exception) {
        }
        bluetoothSocket = null
        conectado = false
        estadoBluetooth = "Desconectado"
    }

    fun enviarComandoESP32(comando: String) {
        val socketActual = bluetoothSocket
        if (socketActual == null || !conectado) {
            mensajeError = "ESP32 no conectado por Bluetooth."
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val payload = if (comando.endsWith("\n")) comando else "$comando\n"
                socketActual.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                socketActual.outputStream.flush()
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    mensajeError = "Error al enviar comando '$comando' al ESP32."
                }
            }
        }
    }

    fun iniciarLecturaTelemetria(socket: BluetoothSocket) {
        listenerJob?.cancel()
        listenerJob = scope.launch(Dispatchers.IO) {
            try {
                val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                while (socket.isConnected) {
                    val linea = reader.readLine() ?: break
                    val limpia = linea.trim()
                    if (limpia.startsWith("{") && limpia.endsWith("}")) {
                        val json = JSONObject(limpia)
                        val stateEsp = json.optString("state", "")
                        val potPct = json.optInt("pot_pct", velocidadEquipo)
                        val pirVal = json.optInt("pir", 0)

                        withContext(Dispatchers.Main) {
                            onPirChange(pirVal)
                            when (stateEsp) {
                                "OPERATIVO" -> {
                                    onEstadoSistemaChange("PRODUCCIÓN")
                                    onVelocidadChange(potPct)
                                }
                                "LOTO_MANTENCION" -> {
                                    onEstadoSistemaChange("MANTENIMIENTO")
                                    onVelocidadChange(0)
                                }
                                "EMERGENCIA" -> {
                                    onEstadoSistemaChange("INTRUSIÓN")
                                    onVelocidadChange(0)
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    conectado = false
                    estadoBluetooth = "Desconectado"
                }
            }
        }
    }

    fun conectarDispositivoBT(device: BluetoothDevice) {
        scope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                estadoBluetooth = "Conectando..."
                mensajeError = ""
            }
            try {
                try { bluetoothSocket?.close() } catch (_: Exception) {}
                val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket.connect()
                withContext(Dispatchers.Main) {
                    bluetoothSocket = socket
                    conectado = true
                    estadoBluetooth = device.name ?: TARGET_BT_NAME
                    mostrarSelectorBT = false
                    mensajeError = ""
                    iniciarLecturaTelemetria(socket)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    conectado = false
                    estadoBluetooth = "Desconectado"
                    mensajeError = "No se pudo conectar a ${device.name ?: device.address}"
                }
            }
        }
    }

    fun autoConectarSiPosible() {
        val btAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (btAdapter?.isEnabled != true) {
            conectado = false
            estadoBluetooth = "Desconectado"
            return
        }
        val tienePermiso = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!tienePermiso) {
            conectado = false
            estadoBluetooth = "Desconectado"
            return
        }
        val objetivo = btAdapter.bondedDevices?.firstOrNull { it.name == TARGET_BT_NAME }
        if (objetivo != null && !conectado) {
            conectarDispositivoBT(objetivo)
        } else if (objetivo == null && !conectado) {
            estadoBluetooth = "Desconectado"
        }
    }

    // Lanzador de Cámara Obligatoria (Bloqueo y Liberación)
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { exito ->
        if (exito && uriFotoPendiente != null) {
            val metadatos = extraerMetadatosFoto(context, uriFotoPendiente!!)
            autenticarFirmaLoto(
                context = context,
                onSuccess = { firma ->
                    if (accionFotoPendiente == "BLOQUEO") {
                        onEstadoSistemaChange("MANTENIMIENTO")
                        onVelocidadChange(0)
                        enviarComandoESP32("LOTO_ON")
                        registrarEventoSeguro(
                            mensaje = "[$unidadActiva] LOTO activado por $rolUsuario (Try-Out + Foto OK).",
                            esAlerta = false,
                            fotoUri = uriFotoPendiente.toString(),
                            metadato = "$metadatos | $firma"
                        )
                        checkEnergiaCero = false
                    } else {
                        onEstadoSistemaChange("PRODUCCIÓN")
                        onVelocidadChange(100)
                        enviarComandoESP32("RESET")
                        registrarEventoSeguro(
                            mensaje = "[$unidadActiva] LOTO liberado por $rolUsuario (Área segura + Foto OK).",
                            esAlerta = false,
                            fotoUri = uriFotoPendiente.toString(),
                            metadato = "Liberación | $metadatos | $firma"
                        )
                        checkLiberacionSegura = false
                    }
                    mensajeError = ""
                },
                onError = { error -> mensajeError = error }
            )
        } else {
            mensajeError = "Captura cancelada. La evidencia fotográfica es obligatoria."
        }
    }

    fun iniciarFlujoCamara(tipoAccion: String) {
        mensajeError = ""
        val tienePermisoCamara = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!tienePermisoCamara) {
            accionFotoPendiente = tipoAccion
            mensajeError = "Acepta el permiso de cámara para tomar la evidencia LOTO."
            return
        }

        try {
            accionFotoPendiente = tipoAccion
            val uri = crearUriParaFoto(context)
            uriFotoPendiente = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            mensajeError = "Error al abrir cámara: ${e.localizedMessage}"
        }
    }

    // Permisos en tiempo de ejecución + Conexión automática al iniciar
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        autoConectarSiPosible()
    }

    DisposableEffect(Unit) {
        onDispose {
            cerrarConexionBluetooth()
        }
    }

    LaunchedEffect(Unit) {
        val permisos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.CAMERA
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.CAMERA
            )
        }
        val faltantes = permisos.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (faltantes.isNotEmpty()) {
            permissionLauncher.launch(faltantes.toTypedArray())
        } else {
            autoConectarSiPosible()
        }
    }

    val colorEstado = when (estadoSistema) {
        "PRODUCCIÓN" -> StatusGreen
        "INTRUSIÓN" -> Color(0xFFF44336)
        "MANTENIMIENTO" -> DangerRed
        else -> TechSlate
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Cabecera
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("INAUS ($rolUsuario)", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("UNIDAD: $unidadActiva", color = GoldData, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(
                    onClick = {
                        cerrarConexionBluetooth()
                        navController.navigate("login") { popUpTo(0) { inclusive = true } }
                    },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("Cerrar Sesión", color = GoldData, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Bluetooth,
                        contentDescription = null,
                        tint = if (conectado) StatusGreen else Color(0xFFF44336),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = estadoBluetooth,
                        color = if (conectado) StatusGreen else Color(0xFFF44336),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Botón de enlace Bluetooth real al ESP32
        Button(
            onClick = {
                val btAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                if (btAdapter?.isEnabled == true) {
                    listaDispositivos = btAdapter.bondedDevices?.toList() ?: emptyList()
                    val objetivo = listaDispositivos.firstOrNull { it.name == TARGET_BT_NAME }
                    if (!conectado && objetivo != null) {
                        conectarDispositivoBT(objetivo)
                    } else {
                        mostrarSelectorBT = !mostrarSelectorBT
                    }
                    mensajeError = ""
                } else {
                    mensajeError = "Active el Bluetooth en el equipo para enlazar el ESP32."
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (conectado) StatusGreen else TechSlate
            ),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text(
                text = if (conectado) "ESP32 ENLAZADO ($estadoBluetooth)" else "VINCULAR MÓDULO ESP32 (BLUETOOTH)",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }

        if (mostrarSelectorBT) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(TechSlate)
                    .padding(8.dp)
            ) {
                items(listaDispositivos) { device ->
                    TextButton(
                        onClick = { conectarDispositivoBT(device) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(device.name ?: device.address, color = Color.White)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Tarjeta Principal de Estado
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(155.dp),
            colors = CardDefaults.cardColors(containerColor = colorEstado),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (estadoSistema == "MANTENIMIENTO") Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text("ESTADO DEL EQUIPO", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (estadoSistema == "MANTENIMIENTO") "BLOQUEO LOTO" else estadoSistema,
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Tarjetas de Estado Operacional
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(90.dp),
                colors = CardDefaults.cardColors(containerColor = TechSlate),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("ENLACE HARDWARE", color = PaleHorizon, fontSize = 10.sp)
                    Text(
                        text = if (conectado) "ONLINE" else "OFFLINE",
                        color = if (conectado) StatusGreen else GoldData,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (pirDetectado == 1) "PIR: ACTIVO" else "PIR: LIBRE",
                        color = if (pirDetectado == 1) GoldData else PaleHorizon,
                        fontSize = 10.sp
                    )
                }
            }
            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(90.dp),
                colors = CardDefaults.cardColors(containerColor = TechSlate),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("POTENCIÓMETRO / VEL.", color = PaleHorizon, fontSize = 10.sp)
                    Text("${velocidadEquipo}%", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        if (mensajeError.isNotEmpty()) {
            Text(mensajeError, color = Color(0xFFF44336), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Botón de navegación a Auditoría / Validación Cloud
        OutlinedButton(
            onClick = { navController.navigate("auditoria/$rolUsuario/$unidadActiva") },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldData),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = if (rolUsuario == "SUPERVISOR" || rolUsuario == "PREVENCIONISTA") {
                    "CENTRO DE VALIDACIÓN CLOUD"
                } else {
                    "CONSULTAR AUDITORÍA"
                },
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // ==========================================
        // CONTROLES DIFERENCIADOS POR ROL (RBAC)
        // ==========================================
        if (rolUsuario == "MANTENEDOR") {
            if (estadoSistema != "MANTENIMIENTO") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checkEnergiaCero,
                        onCheckedChange = { checkEnergiaCero = it },
                        colors = CheckboxDefaults.colors(checkedColor = GoldData, uncheckedColor = PaleHorizon)
                    )
                    Text(
                        text = "Declaro haber verificado Energía Cero (Try-Out) en terreno",
                        color = PaleHorizon,
                        fontSize = 12.sp,
                        lineHeight = 14.sp
                    )
                }

                Button(
                    onClick = { iniciarFlujoCamara("BLOQUEO") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    shape = RoundedCornerShape(12.dp),
                    enabled = checkEnergiaCero
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color.White)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "ACTIVAR BLOQUEO LOTO (FOTO + FIRMA)",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checkLiberacionSegura,
                        onCheckedChange = { checkLiberacionSegura = it },
                        colors = CheckboxDefaults.colors(checkedColor = GoldData, uncheckedColor = PaleHorizon)
                    )
                    Text(
                        text = "Declaro haber verificado área despejada y condiciones seguras para liberar",
                        color = PaleHorizon,
                        fontSize = 12.sp,
                        lineHeight = 14.sp
                    )
                }

                Button(
                    onClick = { iniciarFlujoCamara("LIBERACION") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusGreen),
                    shape = RoundedCornerShape(12.dp),
                    enabled = checkLiberacionSegura
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color.White)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "LIBERAR MÁQUINA (FOTO + FIRMA)",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else if (rolUsuario == "OPERADOR") {
            Button(
                onClick = {
                    onEstadoSistemaChange("INTRUSIÓN")
                    onVelocidadChange(0)
                    enviarComandoESP32("E_STOP")
                    registrarEventoSeguro(
                        mensaje = "[$unidadActiva] Parada de emergencia manual accionada por OPERADOR.",
                        esAlerta = true,
                        metadato = "Parada de Emergencia"
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF44336)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("PARADA DE EMERGENCIA MANUAL", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ==========================================
// PANTALLA DE AUDITORÍA HÍBRIDA (SQLite + Coil + Firebase)
// ==========================================
@Composable
fun AuditoriaScreen(
    navController: NavHostController,
    registroAuditoria: SnapshotStateList<EventoAuditoria>,
    dbHelper: InausDatabaseHelper,
    rolUsuario: String,
    unidadActiva: String
) {
    val esAutoridad = rolUsuario == "SUPERVISOR" || rolUsuario == "PREVENCIONISTA"
    var mensajeEstado by remember {
        mutableStateOf(
            if (esAutoridad) "Conectando con Firebase Realtime Database..."
            else "Historial inmutable (SQLite Local + Respaldo Cloud)"
        )
    }
    var sincronizando by remember { mutableStateOf(false) }
    val eventosNube = remember { mutableStateListOf<Pair<String, Map<String, Any>>>() }

    LaunchedEffect(rolUsuario) {
        if (esAutoridad) {
            val refNube = FirebaseDatabase.getInstance().getReference("auditoria_loto")
            refNube.addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    eventosNube.clear()
                    for (child in snapshot.children) {
                        val key = child.key ?: continue
                        @Suppress("UNCHECKED_CAST")
                        val value = child.value as? Map<String, Any> ?: continue
                        eventosNube.add(Pair(key, value))
                    }
                    eventosNube.reverse()
                    mensajeEstado = "Monitor Cloud en tiempo real (${eventosNube.size} registros)"
                }

                override fun onCancelled(error: DatabaseError) {
                    mensajeEstado = "Error al leer Firebase: ${error.message}"
                }
            })
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Text(
            text = if (esAutoridad) "Consola de Validación ($rolUsuario)" else "Auditoría Digital ($rolUsuario)",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Text(mensajeEstado, color = PaleHorizon, fontSize = 12.sp)

        Spacer(modifier = Modifier.height(12.dp))

        if (!esAutoridad) {
            Button(
                onClick = {
                    val pendientes = dbHelper.obtenerHistorial().filter { !it.sincronizado }
                    if (pendientes.isEmpty()) {
                        mensajeEstado = "Todos los registros locales ya están respaldados en Firebase."
                    } else {
                        sincronizando = true
                        mensajeEstado = "Sincronizando ${pendientes.size} eventos con Firebase..."
                        val refNube = FirebaseDatabase.getInstance().getReference("auditoria_loto")
                        var completados = 0

                        pendientes.forEach { evento ->
                            val uniqueKey = refNube.push().key ?: "ev_${System.currentTimeMillis()}_${evento.id}"
                            val payload = mapOf(
                                "id_local" to evento.id,
                                "hora" to evento.hora,
                                "mensaje" to evento.mensaje,
                                "esAlerta" to evento.esAlerta,
                                "unidad" to unidadActiva,
                                "rol_origen" to rolUsuario,
                                "metadato_exif" to evento.metadatoCaptura,
                                "validado" to false,
                                "autorizado_por" to "Pendiente"
                            )
                            refNube.child(uniqueKey).setValue(payload)
                                .addOnSuccessListener {
                                    dbHelper.marcarComoSincronizado(evento.id)
                                    completados++
                                    if (completados == pendientes.size) {
                                        registroAuditoria.clear()
                                        registroAuditoria.addAll(dbHelper.obtenerHistorial())
                                        mensajeEstado = "Éxito: $completados eventos sincronizados en Firebase."
                                        sincronizando = false
                                    }
                                }
                                .addOnFailureListener { error ->
                                    mensajeEstado = "Error de red: ${error.localizedMessage}"
                                    sincronizando = false
                                }
                        }
                    }
                },
                enabled = !sincronizando,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StatusGreen),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = if (sincronizando) "ENVIANDO A FIREBASE..." else "SINCRONIZAR CON FIREBASE",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            if (esAutoridad) {
                items(eventosNube) { (key, datos) ->
                    val mensaje = datos["mensaje"]?.toString() ?: ""
                    val hora = datos["hora"]?.toString() ?: ""
                    val metadato = datos["metadato_exif"]?.toString() ?: ""
                    val esAlerta = datos["esAlerta"] as? Boolean ?: false
                    val validado = datos["validado"] as? Boolean ?: false
                    val autorizadoPor = datos["autorizado_por"]?.toString() ?: "Pendiente"

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = TechSlate),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "• $hora",
                                    color = if (esAlerta) Color(0xFFF44336) else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (validado) "APROBADO" else "PENDIENTE",
                                    color = if (validado) StatusGreen else GoldData,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = mensaje,
                                color = if (esAlerta) Color(0xFFF44336) else Color.White,
                                fontSize = 12.sp
                            )
                            if (metadato.isNotEmpty() && metadato != "N/A") {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(text = metadato, color = PaleHorizon, fontSize = 10.sp)
                            }

                            if (mensaje.contains("LOTO") && !validado) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        val ref = FirebaseDatabase.getInstance().getReference("auditoria_loto").child(key)
                                        ref.child("validado").setValue(true)
                                        ref.child("autorizado_por").setValue(rolUsuario)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = StatusGreen),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(38.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "TOMAR CONOCIMIENTO / VALIDAR LOTO",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else if (validado) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Validado en nube por: $autorizadoPor",
                                    color = GoldData,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                items(registroAuditoria) { evento ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = TechSlate),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (evento.fotoUri != null) {
                                AsyncImage(
                                    model = evento.fotoUri,
                                    contentDescription = "Evidencia LOTO",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(62.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "• ${evento.hora}",
                                        color = if (evento.esAlerta) Color(0xFFF44336) else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (evento.sincronizado) "NUBE" else "LOCAL",
                                        color = if (evento.sincronizado) StatusGreen else GoldData,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = evento.mensaje,
                                    color = if (evento.esAlerta) Color(0xFFF44336) else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = if (evento.esAlerta) FontWeight.Bold else FontWeight.Normal
                                )
                                if (evento.metadatoCaptura != "N/A") {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = evento.metadatoCaptura,
                                        color = PaleHorizon,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = { navController.popBackStack() },
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = GoldData),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Volver al Dashboard", color = NavyDeep, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun InausTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(background = NavyDeep, surface = TechSlate),
        content = content
    )
}
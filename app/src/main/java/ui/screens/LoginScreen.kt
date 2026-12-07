package com.example.iot.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.iot.R
import com.google.firebase.auth.FirebaseAuth

// Paleta corporativa INAUS (Desacoplada para evitar errores de referencia)
private val NavyDeep = Color(0xFF071739)
private val GoldData = Color(0xFFE3C39D)
private val PaleHorizon = Color(0xFFCDD5DB)
private val TechSlate = Color(0xFF4B6382)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(onLoginSuccess: (String, String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var selectedUnit by remember { mutableStateOf("Unidad Robótica Despegadora") }
    var expanded by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    val units = listOf(
        "Unidad Robótica Despegadora",
        "Unidad de Carguío Blanco SM1",
        "Unidad de Carguío Blanco SM2"
    )
    val auth = FirebaseAuth.getInstance()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NavyDeep)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.inaus_logo),
            contentDescription = "Logo INAUS",
            modifier = Modifier.size(150.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text("Control de Acceso Seguro (e-LOTO)", color = PaleHorizon, fontSize = 14.sp)
        Spacer(modifier = Modifier.height(32.dp))

        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = !expanded }
        ) {
            OutlinedTextField(
                value = selectedUnit,
                onValueChange = {},
                readOnly = true,
                label = { Text("Unidad Robótica", color = GoldData) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GoldData,
                    unfocusedBorderColor = PaleHorizon,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(TechSlate)
            ) {
                units.forEach { unit ->
                    DropdownMenuItem(
                        text = { Text(unit, color = Color.White) },
                        onClick = {
                            selectedUnit = unit
                            expanded = false
                        }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Correo corporativo", color = GoldData) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = GoldData,
                unfocusedBorderColor = PaleHorizon,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            )
        )
        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Contraseña", color = GoldData) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = GoldData,
                unfocusedBorderColor = PaleHorizon,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            )
        )
        Spacer(modifier = Modifier.height(24.dp))

        if (errorMessage.isNotEmpty()) {
            Text(
                text = errorMessage,
                color = Color(0xFFF44336),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        Button(
            onClick = {
                if (email.isEmpty() || password.isEmpty()) {
                    errorMessage = "Llene todos los campos"
                    return@Button
                }
                isLoading = true
                errorMessage = ""

                auth.signInWithEmailAndPassword(email.trim(), password.trim())
                    .addOnCompleteListener { task ->
                        isLoading = false
                        if (task.isSuccessful) {
                            val rol = when {
                                email.contains("operador", ignoreCase = true) -> "OPERADOR"
                                email.contains("mantenedor", ignoreCase = true) -> "MANTENEDOR"
                                email.contains("supervisor", ignoreCase = true) -> "SUPERVISOR"
                                email.contains("prevencion", ignoreCase = true) -> "PREVENCIONISTA"
                                else -> "OPERADOR"
                            }
                            onLoginSuccess(rol, selectedUnit)
                        } else {
                            errorMessage = "Credenciales incorrectas"
                        }
                    }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = GoldData),
            shape = RoundedCornerShape(12.dp),
            enabled = !isLoading
        ) {
            Text(
                text = if (isLoading) "VERIFICANDO..." else "INICIAR SESIÓN",
                color = NavyDeep,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
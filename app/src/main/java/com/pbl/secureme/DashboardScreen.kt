package com.pbl.secureme

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DashboardScreen(
    viewModel: SecureMeViewModel,
    onSendSOS: () -> Unit,
    onTriggerFakeCall: () -> Unit,
    onToggleSiren: (Boolean) -> Unit,
    onRequireAuthentication: (onSuccess: () -> Unit) -> Unit
) {
    // Collects live state updates from the ViewModel
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current // Used to launch the phone dialer

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(color = Color(0xFFF5F5F5))
            .padding(24.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("SecureME", color = Color(0xFFD32F2F), fontSize = 24.sp, fontWeight = FontWeight.Black)
                Text("Safety Protocol: Active", color = Color.Gray, fontSize = 12.sp)
            }
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = "Status",
                tint = Color(0xFFFFB74D),
                modifier = Modifier
                    .size(40.dp)
                    .background(Color(0xFFFFF3E0), CircleShape)
                    .padding(8.dp)
            )
        }

        Spacer(modifier = Modifier.height(40.dp))

        // SOS Button with Radar Effect
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Box(modifier = Modifier.size(320.dp).background(Color(0xFFFFEBEE), CircleShape))
            Box(modifier = Modifier.size(240.dp).background(Color(0xFFFFCDD2), CircleShape))
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .background(if (uiState.isSosActive) Color(0xFF388E3C) else Color(0xFFD32F2F), CircleShape)
                    .clickable {
                        if (uiState.isSosActive) {
                            // Require fingerprint to turn OFF
                            onRequireAuthentication {
                                viewModel.deactivateSos()
                                Toast.makeText(context, "SOS Deactivated", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            // Turn ON normally
                            viewModel.triggerSos()
                            onSendSOS()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (uiState.isSosActive) "ACTIVE" else "SOS", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Black)
                    Text(if (uiState.isSosActive) "TAP TO DISABLE" else "TAP TO TRIGGER", color = Color.White, fontSize = 10.sp, letterSpacing = 1.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Location Status Card (UPDATED TO INCLUDE GREEN BADGE)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Row(
                modifier = Modifier.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!uiState.isGpsFixed) {
                    // Loading State
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(Color(0xFFFFB74D), CircleShape)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text("Acquiring Satellite...", fontWeight = FontWeight.Bold, color = Color.DarkGray)
                        Text("Searching for optimal signal...", fontSize = 12.sp, color = Color.LightGray)
                    }
                } else {
                    // Success State: Green Badge!
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Secured",
                        tint = Color(0xFF4CAF50) // Material Green
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "Location Secured",
                        color = Color(0xFF4CAF50),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // 2x2 Action Grid
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ActionCard(
                    modifier = Modifier.weight(1f),
                    title = "PANIC SIREN",
                    icon = Icons.Default.VolumeUp,
                    bgColor = if (uiState.isSirenActive) Color(0xFFD32F2F) else Color(0xFF455A64),
                    onClick = {
                        if (uiState.isSirenActive) {
                            // Require fingerprint to turn OFF
                            onRequireAuthentication {
                                viewModel.toggleSiren(false)
                                onToggleSiren(false)
                            }
                        } else {
                            // Turn ON normally
                            viewModel.toggleSiren(true)
                            onToggleSiren(true)
                        }
                    }
                )
                ActionCard(
                    modifier = Modifier.weight(1f),
                    title = "FAKE CALL",
                    icon = Icons.Default.PhoneCallback,
                    bgColor = Color(0xFF1976D2),
                    onClick = {
                        viewModel.triggerFakeCall()
                        onTriggerFakeCall() // Triggers media player
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ActionCard(
                    modifier = Modifier.weight(1f),
                    title = "POLICE",
                    icon = Icons.Default.LocalPolice,
                    bgColor = Color(0xFFD32F2F),
                    onClick = {
                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:100"))
                        context.startActivity(intent)
                    }
                )
                ActionCard(
                    modifier = Modifier.weight(1f),
                    title = "MEDICAL",
                    icon = Icons.Default.MedicalServices,
                    bgColor = Color(0xFF388E3C),
                    onClick = {
                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:108"))
                        context.startActivity(intent)
                    }
                )
            }
        }
    }
}

@Composable
fun ActionCard(modifier: Modifier, title: String, icon: ImageVector, bgColor: Color, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(90.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bgColor)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = title, tint = Color.White, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text(title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
        }
    }
}
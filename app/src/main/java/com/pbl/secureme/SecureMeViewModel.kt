package com.pbl.secureme

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DashboardUiState(
    val locationStatus: String = "Acquiring Satellite...",
    val locationSubtext: String = "Searching for optimal signal...",
    val isSirenActive: Boolean = false,
    val isSosActive: Boolean = false,
    val isGpsFixed: Boolean = false
)

class SecureMeViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    fun toggleSiren(turnOn: Boolean) {
        _uiState.value = _uiState.value.copy(isSirenActive = turnOn)
    }

    fun triggerSos() {
        _uiState.value = _uiState.value.copy(isSosActive = true)
    }

    fun deactivateSos() {
        _uiState.value = _uiState.value.copy(isSosActive = false)
    }

    fun updateLocation(isFixed: Boolean, lat: Double? = null, lon: Double? = null) {
        if (isFixed) {
            _uiState.value = _uiState.value.copy(
                isGpsFixed = true,
                locationStatus = "Location Secured",
                locationSubtext = "Lat: $lat, Lon: $lon"
            )
        }
    }

    fun triggerFakeCall() { }
}
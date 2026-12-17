package app.orbitly

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Gemeinsamer Zustand zwischen Service und Startscreen. */
object OverlayBus {
    var running by mutableStateOf(false)
    var capturing by mutableStateOf(false)
    var recording by mutableStateOf(false)

    /** 0 = Browser, 1 = Zwischenablage */
    var windowTab by mutableIntStateOf(0)
}

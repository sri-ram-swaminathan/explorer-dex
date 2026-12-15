package com.sri.explorerdex

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import com.sri.explorerdex.ui.DexApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: DexViewModel by viewModels()

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onPermissionsGranted()
    }
    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importModel(it) }
    }
    private val pickMap = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importMap(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val wanted = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(wanted.toTypedArray())

        lifecycleScope.launch {
            vm.events.collect {
                when (it) {
                    UiEvent.PICK_MODEL -> pickModel.launch(arrayOf("*/*"))
                    UiEvent.PICK_MAP -> pickMap.launch(arrayOf("application/zip", "*/*"))
                }
            }
        }
        setContent {
            BackHandler(enabled = vm.screen != Screen.HOME && vm.screen != Screen.SETUP) {
                vm.screen = Screen.HOME
            }
            DexApp(vm)
        }
    }
}

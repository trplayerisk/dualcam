package com.example.dualcam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.dualcam.databinding.ActivityRoleSelectBinding

class RoleSelectActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_DEVICE_NAME = "device_name"
    }

    private lateinit var binding: ActivityRoleSelectBinding
    private var pendingRole: Class<*>? = null

    private val requiredPermissions: Array<String>
        get() = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            pendingRole?.let { launchRole(it) }
        } else {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
        }
        pendingRole = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRoleSelectBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.editDeviceName.setText(defaultDeviceName())

        binding.cardRemote.setOnClickListener { requestRole(RemoteCameraActivity::class.java) }
        binding.cardMonitor.setOnClickListener { requestRole(MonitorActivity::class.java) }
    }

    private fun defaultDeviceName(): String =
        Build.MODEL ?: "Android Cihaz"

    private fun requestRole(roleActivity: Class<*>) {
        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            launchRole(roleActivity)
        } else {
            pendingRole = roleActivity
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun launchRole(roleActivity: Class<*>) {
        val deviceName = binding.editDeviceName.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
            ?: defaultDeviceName()
        startActivity(
            Intent(this, roleActivity).putExtra(EXTRA_DEVICE_NAME, deviceName)
        )
    }
}

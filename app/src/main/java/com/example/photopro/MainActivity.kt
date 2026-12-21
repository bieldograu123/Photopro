package com.example.photopro
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.photopro.databinding.ActivityMainBinding
import org.opencv.android.OpenCVLoader
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private var cap: ImageCapture? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater); setContentView(b.root)
        PhotoPipeline.init(this)
        OpenCVLoader.initDebug()
        b.presetSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            PhotoPipeline.Preset.values().map { it.name })
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 10)
        else startCamera()
        b.captureButton.setOnClickListener {
            android.util.Log.d("PhotoPro", "capture clicked")
            takePhoto()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
                Toast.makeText(this, "Permissão de câmera negada", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            val p = f.get()
            val prev = Preview.Builder().build().also { it.setSurfaceProvider(b.previewView.surfaceProvider) }
            cap = ImageCapture.Builder().build()
            p.unbindAll(); p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, prev, cap)
        }, ContextCompat.getMainExecutor(this))
    }
    private fun takePhoto() {
        val c = cap ?: return
        val file = File(cacheDir, "c_${System.currentTimeMillis()}.jpg")
        c.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    android.util.Log.d("PhotoPro", "saved -> ${file.absolutePath}")
                    val preset = PhotoPipeline.Preset.valueOf(b.presetSpinner.selectedItem.toString())
                    startActivity(Intent(this@MainActivity, ResultActivity::class.java)
                        .putExtra("path", file.absolutePath).putExtra("preset", preset.name))
                }
                override fun onError(e: ImageCaptureException) {
                    Toast.makeText(this@MainActivity, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    android.util.Log.e("PhotoPro", "capture error", e)
                }
            })
    }
}

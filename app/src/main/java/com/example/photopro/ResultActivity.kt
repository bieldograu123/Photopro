package com.example.photopro
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.os.*
import android.provider.MediaStore
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.photopro.databinding.ActivityResultBinding

class ResultActivity : AppCompatActivity() {
    private lateinit var b: ActivityResultBinding
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityResultBinding.inflate(layoutInflater); setContentView(b.root)
        val path = intent.getStringExtra("path")
        val orig = BitmapFactory.decodeFile(path)
        if (orig == null) {
            Toast.makeText(this, "Falha ao ler a foto: $path", Toast.LENGTH_LONG).show()
            finish(); return
        }
        val edited = try {
            PhotoPipeline.process(orig, PhotoPipeline.Preset.valueOf(intent.getStringExtra("preset") ?: "AUTO"))
        } catch (e: Throwable) {
            Toast.makeText(this, "Erro OpenCV: ${e.message}", Toast.LENGTH_LONG).show()
            finish(); return
        }
        b.imageView.setImageBitmap(edited)
        b.btnBefore.setOnClickListener { b.imageView.setImageBitmap(orig) }
        b.btnAfter.setOnClickListener { b.imageView.setImageBitmap(edited) }
        b.btnSave.setOnClickListener {
            val name = "PhotoPro_${System.currentTimeMillis()}.jpg"
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoPro")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)
            uri?.let {
                contentResolver.openOutputStream(it)?.use { os -> edited.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, os) }
                Toast.makeText(this, "Salvo", Toast.LENGTH_LONG).show()
            }
        }
    }
}

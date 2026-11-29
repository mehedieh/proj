package com.mehedi.fndrcam

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityViewerBinding

class ViewerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(b.root)
        val uri = intent.getStringExtra("uri")
        uri?.let { b.image.setImageURI(Uri.parse(it)) }
        b.backButton.setOnClickListener { finish() }
        b.cropButton.setOnClickListener {
            if (uri != null) startActivity(Intent(this, CropActivity::class.java).putExtra("uri", uri))
        }
    }
}

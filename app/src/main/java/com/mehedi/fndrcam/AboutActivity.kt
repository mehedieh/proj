package com.mehedi.fndrcam

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityAboutBinding

class AboutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)

        b.github.text = "GITHUB — ${getString(R.string.github_handle)} ↗"
        b.instagram.text = "INSTAGRAM — ${getString(R.string.instagram_handle)} ↗"

        b.github.setOnClickListener { open(getString(R.string.github_url)) }
        b.instagram.setOnClickListener { open(getString(R.string.instagram_url)) }
        b.coffee.setOnClickListener { com.mehedi.fndrcam.editor.ui.Sheets.coffee(this) }
        if (!BuildConfig.SHOW_DONATE) b.coffee.visibility = android.view.View.GONE
        b.backButton.setOnClickListener { finish() }
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show()
        }
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }
}

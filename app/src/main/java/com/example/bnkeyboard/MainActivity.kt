package com.example.bnkeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        layout.addView(TextView(this).apply {
            text = "বাংলা কিবোর্ড সেটআপ\n\n" +
                "১. নিচের 'কিবোর্ড সেটিংস' বাটনে চাপুন\n" +
                "২. 'বাংলা কিবোর্ড' চালু (ON) করুন\n" +
                "৩. 'কিবোর্ড পরিবর্তন' বাটনে গিয়ে এটি বেছে নিন\n" +
                "৪. ভয়েস টাইপিংয়ের জন্য মাইক্রোফোন অনুমতি দিন"
            textSize = 17f
        })

        layout.addView(Button(this).apply {
            text = "কিবোর্ড সেটিংস খুলুন"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        })

        layout.addView(Button(this).apply {
            text = "কিবোর্ড পরিবর্তন করুন"
            setOnClickListener {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
        })

        layout.addView(Button(this).apply {
            text = "মাইক্রোফোন অনুমতি দিন"
            setOnClickListener { requestMic() }
        })

        layout.addView(EditText(this).apply {
            hint = "এখানে টাইপ করে পরীক্ষা করুন"
        })

        setContentView(layout)
    }

    private fun requestMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onStart() {
        super.onStart()
        requestMic()
    }
}

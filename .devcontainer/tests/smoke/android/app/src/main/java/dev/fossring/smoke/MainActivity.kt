package dev.fossring.smoke

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    private external fun add(a: Int, b: Int): Int

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = add(2, 3).toString() })
    }

    companion object {
        init {
            System.loadLibrary("smoke_jni")
        }
    }
}

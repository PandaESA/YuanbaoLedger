package com.yuanbao.ledger

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

/** Gives the OS a distinct task to pair with the app under test. */
class SplitCompanionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "分屏陪测"
            gravity = Gravity.CENTER
        })
    }
}

package com.taiflag.pubg

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var pingText: TextView
    private lateinit var configInput: EditText
    private lateinit var toggleBtn: Button

    private val backend by lazy { GoBackend(applicationContext) }
    private var isConnected = false

    private val tunnel = object : Tunnel {
        override fun getName() = "TaifLagPUBG"
        override fun onStateChange(newState: Tunnel.State) {
            isConnected = (newState == Tunnel.State.UP)
            runOnUiThread { updateUiState() }
        }
    }

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                connectTunnel()
            } else {
                statusText.text = "الحالة: تم رفض إذن الـ VPN من النظام"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("taiflag_prefs", Context.MODE_PRIVATE)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F1419"))
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(42, 64, 42, 64)
        }

        val title = TextView(this).apply {
            text = "TaifLag - محسن شبكة ببجي"
            textSize = 22f
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }

        statusText = TextView(this).apply {
            text = "الحالة: غير متصل (ببجي فقط)"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.parseColor("#1C252E"))
        }

        pingText = TextView(this).apply {
            text = "اضغط فحص البنق لقياس الاتصال بالشرق الأوسط"
            textSize = 14f
            setTextColor(Color.parseColor("#B0BEC5"))
            setPadding(24, 24, 24, 24)
        }

        val pingBtn = Button(this).apply {
            text = "فحص بنق الشرق الأوسط (البحرين + جدة)"
            setBackgroundColor(Color.parseColor("#1E88E5"))
            setTextColor(Color.WHITE)
            setOnClickListener { runPingTest() }
        }

        val configLabel = TextView(this).apply {
            text = "\nإعداد السيرفر الوسيط (WireGuard Config):"
            textSize = 14f
            setTextColor(Color.parseColor("#ECEFF1"))
            setPadding(0, 24, 0, 12)
        }

        configInput = EditText(this).apply {
            hint = "الصق هنا إعداد السيرفر ([Interface] ... [Peer] ...)"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1C252E"))
            setPadding(24, 24, 24, 24)
            minLines = 7
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(prefs.getString("wg_config", ""))
        }

        toggleBtn = Button(this).apply {
            text = "تفعيل النفق لببجي فقط"
            setBackgroundColor(Color.parseColor("#00C853"))
            setTextColor(Color.BLACK)
            setOnClickListener {
                prefs.edit().putString("wg_config", configInput.text.toString()).apply()
                if (isConnected) {
                    disconnectTunnel()
                } else {
                    prepareAndConnect()
                }
            }
        }

        val launchPubgBtn = Button(this).apply {
            text = "تشغيل ببجي موبايل"
            setBackgroundColor(Color.parseColor("#FF9100"))
            setTextColor(Color.BLACK)
            setOnClickListener {
                val launchIntent = packageManager.getLaunchIntentForPackage("com.tencent.ig")
                if (launchIntent != null) {
                    startActivity(launchIntent)
                } else {
                    statusText.text = "لم يتم العثور على لعبة ببجي العالمية (com.tencent.ig)"
                }
            }
        }

        layout.addView(title)
        layout.addView(statusText)
        layout.addView(pingText)
        layout.addView(pingBtn)
        layout.addView(configLabel)
        layout.addView(configInput)
        layout.addView(toggleBtn)
        layout.addView(launchPubgBtn)
        root.addView(layout)
        setContentView(root)
    }

    private fun prepareAndConnect() {
        val raw = configInput.text.toString().trim()
        if (raw.isEmpty()) {
            statusText.text = "الصق إعداد السيرفر الوسيط أولاً!"
            return
        }
        val prepareIntent = GoBackend.VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            connectTunnel()
        }
    }

    private fun injectPubgOnly(rawConfig: String): String {
        if (rawConfig.contains("IncludedApplications", ignoreCase = true)) {
            return rawConfig
        }
        return rawConfig.replaceFirst(
            "[Interface]",
            "[Interface]\nIncludedApplications = com.tencent.ig"
        )
    }

    private fun connectTunnel() {
        val raw = configInput.text.toString().trim()
        statusText.text = "جاري الاتصال وعزل ببجي..."
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val finalConf = injectPubgOnly(raw)
                val cfg = Config.parse(ByteArrayInputStream(finalConf.toByteArray(Charsets.UTF_8)))
                backend.setState(tunnel, Tunnel.State.UP, cfg)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "خطأ في الإعداد: ${e.message}"
                }
            }
        }
    }

    private fun disconnectTunnel() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                backend.setState(tunnel, Tunnel.State.DOWN, null)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "خطأ عند الإيقاف: ${e.message}"
                }
            }
        }
    }

    private fun updateUiState() {
        if (isConnected) {
            statusText.text = "الحالة: متصل ✅ (ببجي معزولة عبر النفق)"
            toggleBtn.text = "إيقاف النفق"
            toggleBtn.setBackgroundColor(Color.parseColor("#D50000"))
            toggleBtn.setTextColor(Color.WHITE)
        } else {
            statusText.text = "الحالة: غير متصل"
            toggleBtn.text = "تفعيل النفق لببجي فقط"
            toggleBtn.setBackgroundColor(Color.parseColor("#00C853"))
            toggleBtn.setTextColor(Color.BLACK)
        }
    }

    private fun runPingTest() {
        pingText.text = "جاري قياس البنق والتذبذب..."
        lifecycleScope.launch(Dispatchers.IO) {
            val bahrain = measureHost("dynamodb.me-south-1.amazonaws.com", 443)
            val jeddah = measureHost("1.1.1.1", 443)
            withContext(Dispatchers.Main) {
                pingText.text = "سيرفر البحرين (ME): $bahrain\nسيرفر جدة (CF): $jeddah"
            }
        }
    }

    private fun measureHost(host: String, port: Int): String {
        val times = mutableListOf<Long>()
        repeat(5) {
            try {
                val start = System.currentTimeMillis()
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 2500)
                }
                times.add(System.currentTimeMillis() - start)
            } catch (_: Exception) {
            }
        }
        if (times.isEmpty()) return "فشل الاتصال"
        val avg = times.average().toInt()
        val jitter = if (times.size > 1) {
            times.zipWithNext { a, b -> abs(a - b) }.average().toInt()
        } else 0
        return "${avg}ms (التذبذب Jitter: ${jitter}ms)"
    }
}

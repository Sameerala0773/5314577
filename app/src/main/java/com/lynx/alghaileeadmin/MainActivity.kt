package com.lynx.alghaileeadmin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.lynx.alghaileeadmin.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var lastCode = ""
    private var allCustomers = JSONArray()
    private val defaultSbUrl = "https://qmliusozdeblzayhwqet.supabase.co"
    private val defaultSbKey = "sb_publishable_t4YNsWQ-r8WxleBHolSm6g_VF_LDDxt"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("ag_admin_prefs", MODE_PRIVATE)
        binding.etSbUrl.setText(prefs.getString("sb_url", defaultSbUrl))
        binding.etSbKey.setText(prefs.getString("sb_key", defaultSbKey))

        binding.btnUnlock.setOnClickListener {
            val savedPin = prefs.getString("pin", "773108") ?: "773108"
            val entered = binding.etAdminPin.text.toString().trim()
            if (entered == savedPin) {
                binding.screenPin.visibility = View.GONE
                binding.screenAdmin.visibility = View.VISIBLE
                refreshAllData()
            } else {
                Toast.makeText(this, "رمز PIN غير صحيح", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRefreshAll.setOnClickListener { refreshAllData() }

        binding.tabCustomers.setOnClickListener { switchTab(0) }
        binding.tabOrders.setOnClickListener { switchTab(1) }
        binding.tabSupport.setOnClickListener { switchTab(2) }
        binding.tabTools.setOnClickListener { switchTab(3) }

        binding.etSearchCustomer.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderCustomers(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnGenCode.setOnClickListener {
            val ph = binding.etQuickPhone.text.toString().trim()
            if (ph.length < 7) {
                Toast.makeText(this, "أدخل رقم هاتف صحيح", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lastCode = computeActivationCode(ph)
            binding.tvGeneratedCode.text = lastCode
        }

        binding.btnCopyGenCode.setOnClickListener {
            if (lastCode.isBlank()) return@setOnClickListener
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ag_code", lastCode))
            Toast.makeText(this, "تم نسخ الكود: $lastCode", Toast.LENGTH_SHORT).show()
        }

        binding.btnSendGenWa.setOnClickListener {
            val ph = binding.etQuickPhone.text.toString().trim()
            if (ph.length < 7 || lastCode.isBlank()) {
                Toast.makeText(this, "ولّد الكود وأدخل رقم الهاتف أولاً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            sendCodeToWhatsapp(ph, lastCode)
        }

        binding.btnSaveSettings.setOnClickListener {
            val ed = prefs.edit()
                .putString("sb_url", binding.etSbUrl.text.toString().trim().ifEmpty { defaultSbUrl })
                .putString("sb_key", binding.etSbKey.text.toString().trim().ifEmpty { defaultSbKey })
            val np = binding.etNewPin.text.toString().trim()
            if (np.length >= 4) ed.putString("pin", np)
            ed.apply()
            Toast.makeText(this, "✅ تم حفظ إعدادات الإدارة", Toast.LENGTH_SHORT).show()
            refreshAllData()
        }
    }

    private fun sbUrl(): String = getSharedPreferences("ag_admin_prefs", MODE_PRIVATE).getString("sb_url", defaultSbUrl)?.ifBlank { defaultSbUrl }?.trimEnd('/') ?: defaultSbUrl
    private fun sbKey(): String = getSharedPreferences("ag_admin_prefs", MODE_PRIVATE).getString("sb_key", defaultSbKey)?.ifBlank { defaultSbKey } ?: defaultSbKey

    private fun switchTab(idx: Int) {
        binding.panelCustomers.visibility = if (idx == 0) View.VISIBLE else View.GONE
        binding.panelOrders.visibility = if (idx == 1) View.VISIBLE else View.GONE
        binding.panelSupport.visibility = if (idx == 2) View.VISIBLE else View.GONE
        binding.panelTools.visibility = if (idx == 3) View.VISIBLE else View.GONE
    }

    private fun sbGetSafe(primaryPath: String, fallbackPath: String): Pair<JSONArray, String?> {
        return try {
            Pair(sbGet(primaryPath), null)
        } catch (e1: Exception) {
            try {
                Pair(sbGet(fallbackPath), null)
            } catch (e2: Exception) {
                Pair(JSONArray(), e2.message ?: "خطأ اتصال")
            }
        }
    }

    private fun refreshAllData() {
        binding.tvAdminStats.text = "جاري تحميل البيانات من Supabase..."
        lifecycleScope.launch(Dispatchers.IO) {
            val (cArr, cErr) = sbGetSafe("/rest/v1/customers?select=*&order=id.desc&limit=50", "/rest/v1/customers?select=*&limit=50")
            val (oArr, oErr) = sbGetSafe("/rest/v1/orders?select=*&order=id.desc&limit=40", "/rest/v1/orders?select=*&limit=40")
            val (sArr, sErr) = sbGetSafe("/rest/v1/support_messages?select=*&order=id.desc&limit=40", "/rest/v1/support_messages?select=*&limit=40")

            var totalBal = 0.0
            var pendingCount = 0
            for (i in 0 until cArr.length()) {
                val c = cArr.getJSONObject(i)
                totalBal += c.optDouble("balance_usd", 0.0)
                if (c.optString("status") != "active") pendingCount++
            }

            withContext(Dispatchers.Main) {
                allCustomers = cArr
                val errs = listOfNotNull(
                    cErr?.let { "العملاء: $it" },
                    oErr?.let { "الطلبات: $it" },
                    sErr?.let { "الرسائل: $it" }
                )
                if (errs.size == 3) {
                    binding.tvAdminStats.text = "تعذر الاتصال: ${errs.first()}"
                } else {
                    val baseStats = "العملاء: ${cArr.length()} (معلّق: $pendingCount) • الطلبات: ${oArr.length()} • الأرصدة: $${String.format(java.util.Locale.US, "%.2f", totalBal)}"
                    binding.tvAdminStats.text = if (errs.isEmpty()) baseStats else "$baseStats (${errs.joinToString(" | ")})"
                }
                renderCustomers(binding.etSearchCustomer.text.toString())
                renderOrders(oArr)
                renderSupport(sArr)
            }
        }
    }

    private fun renderCustomers(query: String) {
        binding.listCustomersContainer.removeAllViews()
        val q = query.trim().lowercase()
        for (i in 0 until allCustomers.length()) {
            val c = allCustomers.getJSONObject(i)
            val name = c.optString("full_name", "بدون اسم")
            val phone = c.optString("phone", "")
            val code = c.optString("customer_code", "")
            val status = c.optString("status", "pending")
            val bal = c.optDouble("balance_usd", 0.0)
            val purpose = c.optString("purpose", "")

            if (q.isNotBlank() && !name.lowercase().contains(q) && !phone.lowercase().contains(q) && !code.lowercase().contains(q)) {
                continue
            }

            val card = makeCardView(
                title = "$name  ${if (status == "active") "✅ مفعل" else "⏳ معلّق"}",
                subtitle = "📞 $phone • كود: $code\n💰 الرصيد: $${String.format("%.2f", bal)} • النشاط: $purpose",
                accent = if (status == "active") "#10B981" else "#F59E0B"
            )
            card.setOnClickListener { showCustomerActions(c) }
            binding.listCustomersContainer.addView(card)
        }
    }

    private fun showCustomerActions(c: JSONObject) {
        val name = c.optString("full_name", "عميل")
        val phone = c.optString("phone", "")
        val currentBal = c.optDouble("balance_usd", 0.0)
        val genCode = computeActivationCode(phone)
        val existingCode = c.optString("customer_code", genCode).ifBlank { genCode }

        val opts = arrayOf(
            "✅ تفعيل الحساب وإرسال الكود للعميل (واتساب)",
            "💰 تعديل رصيد العميل (الحالي: $${String.format("%.2f", currentBal)})",
            "💬 فتح الدردشة والرد على العميل",
            "📲 مراسلة العميل على واتساب مباشرة",
            "⏸️ تعليق / إيقاف الحساب"
        )
        AlertDialog.Builder(this)
            .setTitle("$name ($phone)")
            .setItems(opts) { _, idx ->
                when (idx) {
                    0 -> activateCustomerAndNotify(phone, existingCode, currentBal)
                    1 -> showEditBalanceDialog(phone, existingCode, currentBal)
                    2 -> openSupportChatDialog(phone, name)
                    3 -> openWhatsapp(phone, "مرحباً $name، معك إدارة الغيلي كاش.")
                    4 -> updateCustomerStatus(phone, "pending", currentBal)
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun activateCustomerAndNotify(phone: String, code: String, bal: Double) {
        lifecycleScope.launch(Dispatchers.IO) {
            val payload = JSONObject().put("status", "active").put("customer_code", code).put("balance_usd", bal)
            val ok = sbPatch("/rest/v1/customers?phone=eq.${URLEncoder.encode(phone, "UTF-8")}", payload)
            withContext(Dispatchers.Main) {
                if (ok) {
                    Toast.makeText(this@MainActivity, "✅ تم تفعيل الحساب وإعداد الكود: $code", Toast.LENGTH_SHORT).show()
                    refreshAllData()
                    sendCodeToWhatsapp(phone, code)
                } else {
                    Toast.makeText(this@MainActivity, "تعذر تحديث الحساب في Supabase", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun updateCustomerStatus(phone: String, status: String, bal: Double) {
        lifecycleScope.launch(Dispatchers.IO) {
            val payload = JSONObject().put("status", status).put("balance_usd", bal)
            val ok = sbPatch("/rest/v1/customers?phone=eq.${URLEncoder.encode(phone, "UTF-8")}", payload)
            withContext(Dispatchers.Main) {
                Toast.makeText(this@MainActivity, if (ok) "تم تحديث الحالة" else "فشل التحديث", Toast.LENGTH_SHORT).show()
                refreshAllData()
            }
        }
    }

    private fun showEditBalanceDialog(phone: String, code: String, currentBal: Double) {
        val et = EditText(this).apply {
            setText(String.format("%.2f", currentBal))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(36, 28, 36, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("تعديل الرصيد بالدولار ($)")
            .setView(et)
            .setPositiveButton("حفظ") { _, _ ->
                val newBal = et.text.toString().toDoubleOrNull() ?: currentBal
                lifecycleScope.launch(Dispatchers.IO) {
                    val payload = JSONObject().put("balance_usd", newBal).put("status", "active").put("customer_code", code)
                    val ok = sbPatch("/rest/v1/customers?phone=eq.${URLEncoder.encode(phone, "UTF-8")}", payload)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, if (ok) "✅ تم تحديث الرصيد إلى $$newBal" else "فشل تحديث الرصيد", Toast.LENGTH_SHORT).show()
                        refreshAllData()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun renderOrders(arr: JSONArray) {
        binding.listOrdersContainer.removeAllViews()
        if (arr.length() == 0) {
            binding.listOrdersContainer.addView(makeCardView("لا توجد طلبات حالياً", "ستظهر طلبات الإيداع والسحب والتداول هنا.", "#94A3B8"))
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val op = o.optString("order_type", "طلب")
            val coin = o.optString("coin", "USD")
            val usd = o.optDouble("amount_usd", 0.0)
            val cname = o.optString("customer_name", "عميل")
            val ccode = o.optString("customer_code", "")
            val plat = o.optString("platform", "")
            val addr = o.optString("wallet_address", "")

            val card = makeCardView(
                title = "⚡ $op $coin • $${String.format("%.2f", usd)}",
                subtitle = "👤 $cname ($ccode)\n🏦 الوسيلة: $plat\n🔗 المرجع/العنوان: $addr",
                accent = "#00D4FF"
            )
            card.setOnClickListener { showOrderActions(o) }
            binding.listOrdersContainer.addView(card)
        }
    }

    private fun showOrderActions(o: JSONObject) {
        val op = o.optString("order_type", "طلب")
        val usd = o.optDouble("amount_usd", 0.0)
        val ccode = o.optString("customer_code", "")
        val cname = o.optString("customer_name", "العميل")
        val orderId = o.optInt("id", -1)

        val opts = arrayOf(
            "✅ اعتماد الطلب وتحديث رصيد العميل (+ / - $$usd)",
            "🗑️ حذف الطلب بعد المعالجة"
        )
        AlertDialog.Builder(this)
            .setTitle("إدارة طلب $op — $cname")
            .setItems(opts) { _, idx ->
                when (idx) {
                    0 -> applyOrderToCustomerBalance(ccode, op, usd)
                    1 -> if (orderId > 0) deleteOrder(orderId)
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun applyOrderToCustomerBalance(ccode: String, op: String, usd: Double) {
        if (ccode.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val q = URLEncoder.encode(ccode, "UTF-8")
                val arr = sbGet("/rest/v1/customers?customer_code=eq.$q&select=*")
                if (arr.length() > 0) {
                    val c = arr.getJSONObject(0)
                    val cur = c.optDouble("balance_usd", 0.0)
                    val phone = c.optString("phone", "")
                    val newBal = if (op == "سحب") (cur - usd).coerceAtLeast(0.0) else (cur + usd)
                    sbPatch("/rest/v1/customers?customer_code=eq.$q", JSONObject().put("balance_usd", newBal).put("status", "active"))
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "✅ تم اعتماد $op وتحديث الرصيد إلى $$newBal", Toast.LENGTH_LONG).show()
                        refreshAllData()
                        if (phone.isNotBlank()) {
                            openWhatsapp(phone, "✅ تم اعتماد طلبك ($op بقيمة $$usd) في الغيلي كاش. رصيدك الحالي: $$newBal")
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun deleteOrder(orderId: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val conn = (URL("${sbUrl()}/rest/v1/orders?id=eq.$orderId").openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    setRequestProperty("apikey", sbKey())
                    if (sbKey().startsWith("eyJ")) setRequestProperty("Authorization", "Bearer ${sbKey()}")
                }
                conn.responseCode
                conn.disconnect()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "تم حذف الطلب", Toast.LENGTH_SHORT).show()
                    refreshAllData()
                }
            } catch (_: Exception) {}
        }
    }

    private fun renderSupport(arr: JSONArray) {
        binding.listSupportContainer.removeAllViews()
        if (arr.length() == 0) {
            binding.listSupportContainer.addView(makeCardView("لا توجد رسائل دعم", "رسائل العملاء وطلبات استرجاع الكود ستظهر هنا.", "#94A3B8"))
            return
        }
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val ph = m.optString("customer_phone", "")
            val sender = m.optString("sender", "client")
            val msg = m.optString("message", "")
            val card = makeCardView(
                title = "${if (sender == "admin") "🛡️ رد الإدارة" else "📩 عميل"} • $ph",
                subtitle = msg,
                accent = if (sender == "admin") "#10B981" else "#F43F5E"
            )
            card.setOnClickListener {
                val code = computeActivationCode(ph)
                val opts = arrayOf(
                    "🔑 إرسال كود العميل ($code) عبر واتساب",
                    "💬 الرد داخل دردشة التطبيق"
                )
                AlertDialog.Builder(this)
                    .setTitle("الرد على $ph")
                    .setItems(opts) { _, idx ->
                        if (idx == 0) sendCodeToWhatsapp(ph, code)
                        else openSupportChatDialog(ph, ph)
                    }
                    .setNegativeButton("إغلاق", null)
                    .show()
            }
            binding.listSupportContainer.addView(card)
        }
    }

    private fun openSupportChatDialog(phone: String, name: String) {
        val et = EditText(this).apply {
            hint = "اكتب رد الإدارة للعميل..."
            setPadding(36, 28, 36, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("💬 مراسلة $name")
            .setView(et)
            .setPositiveButton("إرسال") { _, _ ->
                val msg = et.text.toString().trim()
                if (msg.isBlank()) return@setPositiveButton
                lifecycleScope.launch(Dispatchers.IO) {
                    val payload = JSONObject().put("customer_phone", phone).put("sender", "admin").put("message", msg)
                    val ok = sbPost("/rest/v1/support_messages", payload)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, if (ok) "✅ تم إرسال الرد" else "فشل الإرسال", Toast.LENGTH_SHORT).show()
                        refreshAllData()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun makeCardView(title: String, subtitle: String, accent: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(32, 26, 32, 26)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 18
            }
        }
        val tvT = TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(Color.parseColor(accent))
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val tvS = TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 8, 0, 0)
        }
        box.addView(tvT)
        box.addView(tvS)
        return box
    }

    private fun sbGet(path: String): JSONArray {
        val conn = (URL("${sbUrl()}$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "AlGhaileeAdmin/3.0")
            setRequestProperty("apikey", sbKey())
            if (sbKey().startsWith("eyJ")) setRequestProperty("Authorization", "Bearer ${sbKey()}")
        }
        val rc = conn.responseCode
        val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
        val txt = stream?.bufferedReader()?.readText().orEmpty()
        conn.disconnect()
        if (rc !in 200..299) {
            throw RuntimeException("HTTP $rc")
        }
        return JSONArray(txt)
    }

    private fun sbPost(path: String, payload: JSONObject): Boolean {
        return try {
            val conn = (URL("${sbUrl()}$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("apikey", sbKey())
                if (sbKey().startsWith("eyJ")) setRequestProperty("Authorization", "Bearer ${sbKey()}")
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val rc = conn.responseCode
            conn.disconnect()
            rc in 200..299
        } catch (_: Exception) { false }
    }

    private fun sbPatch(path: String, payload: JSONObject): Boolean {
        return try {
            val conn = (URL("${sbUrl()}$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "PATCH"
                doOutput = true
                setRequestProperty("apikey", sbKey())
                if (sbKey().startsWith("eyJ")) setRequestProperty("Authorization", "Bearer ${sbKey()}")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "return=minimal")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val rc = conn.responseCode
            conn.disconnect()
            rc in 200..299
        } catch (_: Exception) { false }
    }

    private fun computeActivationCode(phoneRaw: String): String {
        val digits = phoneRaw.filter { it.isDigit() }
        val secret = "AlGhaileeCash_YE_2026_Secret"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val hex = mac.doFinal(digits.toByteArray(Charsets.UTF_8)).take(4).joinToString("") { "%02X".format(it) }
        return "AGC-$hex"
    }

    private fun sendCodeToWhatsapp(phone: String, code: String) {
        val msg = "تم تفعيل حسابك في الغيلي كاش! كود التفعيل الخاص بك: $code"
        openWhatsapp(phone, msg)
    }

    private fun openWhatsapp(phone: String, message: String) {
        val digits = phone.filter { it.isDigit() }
        val url = "https://wa.me/$digits?text=${URLEncoder.encode(message, "UTF-8")}"
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

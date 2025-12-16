package com.example.mariaapp.viewmodel

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mariaapp.GMailSender
import com.example.mariaapp.model.BakeryOrder
import com.example.mariaapp.model.BakeryRepository
import com.example.mariaapp.model.OrderItem
import com.example.mariaapp.model.Product
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BakeryViewModel : ViewModel() {
    private val repository = BakeryRepository()

    // --- 1. UI 狀態 ---
    private val _orders = MutableStateFlow<List<BakeryOrder>>(emptyList())
    val orders: StateFlow<List<BakeryOrder>> = _orders.asStateFlow()

    private val _cart = MutableStateFlow<List<OrderItem>>(emptyList())
    val cart: StateFlow<List<OrderItem>> = _cart.asStateFlow()

    // 目前選擇的日期 (預設今天)
    private val _selectedDate = MutableStateFlow(getTodayDate())
    val selectedDate: StateFlow<String> = _selectedDate.asStateFlow()

    // 即時庫存狀況
    private val _soldQtyMap = MutableStateFlow<Map<String, Int>>(emptyMap())
    val soldQtyMap: StateFlow<Map<String, Int>> = _soldQtyMap.asStateFlow()

    // SharedPreferences 用來記住帳號
    private var prefs: SharedPreferences? = null

    // 限制：每個時段最大單量
    private val MAX_ORDERS_PER_SLOT = 3

    init {
        fetchOrders()
    }

    // --- 2. 初始化與帳號功能 ---

    fun initSharedPrefs(context: Context) {
        prefs = context.getSharedPreferences("MariaApp", Context.MODE_PRIVATE)
    }

    fun getSavedUser(): Pair<String, String> {
        val name = prefs?.getString("user_name", "") ?: ""
        val email = prefs?.getString("user_email", "") ?: ""
        return Pair(name, email)
    }

    // --- 3. 核心邏輯 (日期與庫存) ---

    private fun fetchOrders() {
        viewModelScope.launch {
            repository.getOrdersStream().collect { list ->
                _orders.value = list
                recalculateInventory()
            }
        }
    }

    fun updateDate(date: String) {
        _selectedDate.value = date
        recalculateInventory()
    }

    private fun recalculateInventory() {
        val targetDate = _selectedDate.value
        val dayOrders = _orders.value.filter { it.pickupDate == targetDate && it.status != "cancelled" }

        val map = mutableMapOf<String, Int>()
        dayOrders.forEach { order ->
            order.items.forEach { item ->
                val current = map.getOrDefault(item.name, 0)
                map[item.name] = current + item.qty
            }
        }
        _soldQtyMap.value = map
    }

    // --- 4. 購物車功能 ---

    fun updateCartQty(product: Product, delta: Int) {
        val currentList = _cart.value.toMutableList()
        val existing = currentList.find { it.name == product.name }

        if (existing != null) {
            val newQty = existing.qty + delta
            if (newQty <= 0) {
                currentList.remove(existing)
            } else {
                val sold = _soldQtyMap.value[product.name] ?: 0
                val limit = 20

                if (sold + newQty <= limit) {
                    val index = currentList.indexOf(existing)
                    currentList[index] = existing.copy(qty = newQty)
                }
            }
        } else if (delta > 0) {
            val sold = _soldQtyMap.value[product.name] ?: 0
            val limit = 20

            if (sold + 1 <= limit) {
                // ✅ 修正 Bug：這裡必須把 price 帶入，不然結帳金額會是 0
                currentList.add(OrderItem(name = product.name, qty = 1, price = product.price))
            }
        }
        _cart.value = currentList
    }

    // --- 5. 訂單送出與檢查 ---

    fun isSlotFull(timeSlot: String): Boolean {
        val count = _orders.value.count {
            it.pickupDate == _selectedDate.value &&
                    it.pickupTime == timeSlot &&
                    it.status != "cancelled"
        }
        return count >= MAX_ORDERS_PER_SLOT
    }

    // ✅ 新增：檢查時段是否過期 (CustomerScreen 會呼叫這個)
    fun isSlotExpired(timeSlot: String): Boolean {
        try {
            val now = Date()
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

            // 組合「選擇的日期」+「時段」
            // 例如： "2025-12-16" + " " + "14:00"
            val targetDateTimeStr = "${_selectedDate.value} $timeSlot"
            val targetTime = format.parse(targetDateTimeStr)

            // 如果目標時間在現在之前 (before now)，就是過期
            return targetTime?.before(now) == true
        } catch (e: Exception) {
            return false
        }
    }

    fun submitOrder(name: String, email: String, timeSlot: String, onSuccess: () -> Unit) {
        prefs?.edit()
            ?.putString("user_name", name)
            ?.putString("user_email", email)
            ?.apply()

        val newOrder = BakeryOrder(
            customerName = name,
            email = email,
            pickupTime = timeSlot,
            items = _cart.value,
            pickupDate = _selectedDate.value,
            status = "pending"
        )

        viewModelScope.launch {
            try {
                repository.addOrder(newOrder)
                _cart.value = emptyList()
                onSuccess()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // --- 6. 員工功能 ---

    fun markOrderAsReady(orderId: String) {
        viewModelScope.launch {
            repository.updateOrderStatus(orderId, "ready")
        }
    }

    fun sendEmailNotification(email: String, name: String, items: List<OrderItem>) {
        viewModelScope.launch {
            val subject = "【瑪利MAMA】取貨通知：$name 您的麵包好囉！"
            val body = """
                親愛的 $name 您好：
                
                您預約在 ${_selectedDate.value} 取貨的麵包已經製作完成。
                
                訂單內容：
                ${items.joinToString("\n") { "- ${it.name} x ${it.qty}" }}
                
                瑪利MAMA 感謝您的支持！
            """.trimIndent()

            try {
                GMailSender.sendEmail(email, subject, body)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun getDailyStats(): Pair<Int, Int> {
        val targetOrders = _orders.value.filter { it.pickupDate == _selectedDate.value }
        val total = targetOrders.size
        val pending = targetOrders.count { it.status == "pending" }
        return Pair(total, pending)
    }

    private fun getTodayDate(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    }
}
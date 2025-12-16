package com.example.mariaapp.model

import com.google.firebase.Timestamp

// 1. 商品定義
data class Product(
    val id: String = "",
    val name: String = "",
    val price: Int = 0,
    val category: String = "麵包",   // ✅ 新增：分類
    val iconName: String = "bread",   // ✅ 新增：圖示名稱
    val maxDailyQty: Int = 20,        // ✅ 新增：每日限量
    val imageRes: Int? = null,        // ✅ 新增：圖片資源 ID
    var qty: Int = 0                  // 暫存數量
)

// 2. 訂單項目
data class OrderItem(
    val name: String = "",
    val qty: Int = 0,
    val price: Int = 0 // ✅ 確保有價格
)

// 3. 訂單主體
data class BakeryOrder(
    val id: String = "",
    val customerName: String = "",
    val email: String = "",
    val pickupTime: String = "",
    val pickupDate: String = "",
    val items: List<OrderItem> = emptyList(),
    val status: String = "pending",
    val timestamp: Timestamp = Timestamp.now()
) {
    val totalPrice: Int
        get() = items.sumOf { it.price * it.qty }
}
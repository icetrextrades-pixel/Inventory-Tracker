package zw.co.mutowei.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import java.math.BigDecimal
import java.math.RoundingMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import zw.co.mutowei.app.data.DatabaseProvider
import zw.co.mutowei.app.data.SaleCartLine
import zw.co.mutowei.app.data.SaleEntity
import zw.co.mutowei.app.data.Shop
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.time.LocalDate
import java.time.ZoneId
import zw.co.mutowei.app.data.BizzyAuditCatalogue

private val SalesInk = Color(0xFF172235)
private val SalesMuted = Color(0xFF7A8492)
private val SalesGold = Color(0xFFD8B978)
private val SalesNavy = Color(0xFF101B2D)
private fun money(minor: Long) = "$" + (minor / 100) + "." + (minor % 100).toString().padStart(2, '0')

@Composable
fun SalesScreen(shop: Shop, padding: PaddingValues) {
    val context = LocalContext.current
    val dao = remember { DatabaseProvider.get(context).stockDao() }
    val products by dao.observeProducts(shop.id).collectAsState(initial = emptyList())
    val sales by dao.observeSales(shop.id).collectAsState(initial = emptyList())
    val outstandingCredits by dao.observeOutstandingCredits(shop.id).collectAsState(initial = emptyList())
    val creditPayments by dao.observeCreditPayments(shop.id).collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    LaunchedEffect(shop) { if (shop == Shop.BIZZY) BizzyAuditCatalogue.seed(dao) }
    val todayStart = remember { LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    val todaySales = sales.filter { it.createdAt >= todayStart }
    val cashToday = todaySales.filter { it.paymentMethod == "CASH" }.sumOf { it.totalMinor }
    val ecoCashToday = todaySales.filter { it.paymentMethod == "ECOCASH" }.sumOf { it.totalMinor }
    val creditRepaymentsToday = creditPayments.filter { it.createdAt >= todayStart }.sumOf { it.amountMinor }
    val creditToday = todaySales.filter { it.paymentMethod == "CREDIT" }.sumOf { (it.totalMinor - it.amountPaidMinor).coerceAtLeast(0L) }
    var search by remember(shop.id) { mutableStateOf("") }
    var cart by remember(shop.id) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var payment by remember { mutableStateOf("CASH") }
    var customerName by remember { mutableStateOf("") }
    var checkoutOpen by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var priceProduct by remember { mutableStateOf<zw.co.mutowei.app.data.ProductEntity?>(null) }
    var priceInput by remember { mutableStateOf("") }
    var repaymentSale by remember { mutableStateOf<SaleEntity?>(null) }
    var repaymentAmount by remember { mutableStateOf("") }
    var repaymentMethod by remember { mutableStateOf("CASH") }
    val cartProducts = cart.mapNotNull { entry -> products.firstOrNull { it.id == entry.key }?.let { it to entry.value } }
    val total = cartProducts.sumOf { it.first.sellingPriceMinor * it.second }
    val filtered = products.filter { it.name.contains(search, ignoreCase = true) }

    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Sales", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = SalesInk)
            Text(shop.displayName + " · checkout", fontSize = 13.sp, color = SalesMuted)
        }
        item {
            OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Find a product") }, leadingIcon = { Icon(Icons.Default.Search, null) }, shape = RoundedCornerShape(13.dp))
        }
        item {
            Surface(color = Color.White, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("TODAY'S TAKINGS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SalesMuted, letterSpacing = 1.1.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Cash", color = SalesMuted, fontSize = 12.sp); Text(money(cashToday), fontWeight = FontWeight.SemiBold, color = SalesInk)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("EcoCash", color = SalesMuted, fontSize = 12.sp); Text(money(ecoCashToday), fontWeight = FontWeight.SemiBold, color = SalesInk)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Credit repayments", color = SalesMuted, fontSize = 12.sp); Text(money(creditRepaymentsToday), fontWeight = FontWeight.SemiBold, color = SalesInk)
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total received", fontWeight = FontWeight.Bold, color = SalesInk); Text(money(cashToday + ecoCashToday + creditRepaymentsToday), fontWeight = FontWeight.Bold, color = SalesNavy)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("New credit today", color = SalesMuted, fontSize = 12.sp); Text(money(creditToday), fontWeight = FontWeight.SemiBold, color = Color(0xFFB94A48))
                    }
                }
            }
        }
        item { Text("PRODUCTS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SalesMuted, letterSpacing = 1.2.sp) }
        if (filtered.isEmpty()) item { Text("No products found. Add products in Stock first.", color = SalesMuted) }
        else items(filtered, key = { it.id }) { product ->
            val qty = cart[product.id] ?: 0
            val priceSet = product.sellingPriceMinor > 0
            Surface(color = Color.White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(product.name, fontWeight = FontWeight.SemiBold, color = SalesInk)
                        Text((if (priceSet) money(product.sellingPriceMinor) else "Price not set") + " · " +
                            product.quantityOnHand + " " + product.baseUnit + " available", fontSize = 11.sp, color = SalesMuted)
                        TextButton(onClick = { priceProduct = product; priceInput = if (priceSet) BigDecimal.valueOf(product.sellingPriceMinor, 2).toPlainString() else "" }) {
                            Text(if (priceSet) "Edit price" else "Set selling price", color = SalesNavy, fontSize = 11.sp)
                        }
                    }
                    IconButton(enabled = qty > 0, onClick = { cart = if (qty <= 1) cart - product.id else cart + (product.id to (qty - 1)) }) {
                        Icon(Icons.Default.Remove, "Decrease")
                    }
                    Text(qty.toString(), fontWeight = FontWeight.Bold, color = SalesInk)
                    IconButton(enabled = priceSet && qty < product.quantityOnHand, onClick = { cart = cart + (product.id to (qty + 1)) }) {
                        Icon(Icons.Default.Add, "Add")
                    }
                }
            }
        }
        item {
            Surface(color = SalesNavy, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("CURRENT SALE", color = SalesGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    if (cartProducts.isEmpty()) Text("Your basket is empty.", color = Color.White.copy(alpha = .8f), fontSize = 13.sp)
                    cartProducts.forEach { entry ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(entry.first.name + " × " + entry.second, color = Color.White, fontSize = 12.sp)
                            Text(money(entry.first.sellingPriceMinor * entry.second), color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = .2f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("TOTAL", color = SalesGold, fontWeight = FontWeight.Bold)
                        Text(money(total), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    }
                    Button(onClick = { checkoutOpen = true }, enabled = cartProducts.isNotEmpty() && !busy,
                        modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = SalesGold, contentColor = SalesNavy),
                        shape = RoundedCornerShape(12.dp)) { Text("Proceed to payment", fontWeight = FontWeight.Bold) }
                }
            }
        }
        if (message != null) item { Text(message!!, color = if (message!!.startsWith("Sale saved")) Color(0xFF267A5B) else Color(0xFFB94A48), fontSize = 12.sp) }
        item { Text("RECENT SALES", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SalesMuted, letterSpacing = 1.2.sp) }
        if (sales.isEmpty()) item { Text("No sales recorded yet.", color = SalesMuted, fontSize = 12.sp) }
        else items(sales.take(20), key = { it.id }) { sale ->
            Surface(color = Color.White, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(when (sale.paymentMethod) { "CASH" -> "Cash sale"; "ECOCASH" -> "EcoCash sale"; else -> "Credit · " + (sale.customerName ?: "Customer") }, fontWeight = FontWeight.SemiBold, color = SalesInk)
                        if (sale.paymentMethod == "CREDIT") Text("Outstanding: " + money((sale.totalMinor - sale.amountPaidMinor).coerceAtLeast(0L)), color = Color(0xFFB94A48), fontSize = 11.sp)
                        Text(SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(sale.createdAt)), fontSize = 11.sp, color = SalesMuted)
                    }
                    Text(money(sale.totalMinor), fontWeight = FontWeight.Bold, color = SalesInk)
                }
            }
        }

        item { Text("OUTSTANDING CREDIT", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SalesMuted, letterSpacing = 1.2.sp) }
        if (outstandingCredits.isEmpty()) item { Text("No unpaid customer balances.", color = SalesMuted, fontSize = 12.sp) }
        else items(outstandingCredits, key = { "credit-" + it.id }) { sale ->
            val balance = (sale.totalMinor - sale.amountPaidMinor).coerceAtLeast(0L)
            Surface(color = Color.White, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(sale.customerName ?: "Customer", fontWeight = FontWeight.SemiBold, color = SalesInk)
                            Text("Credit sale · " + SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(sale.createdAt)), fontSize = 11.sp, color = SalesMuted)
                        }
                        Text(money(balance), color = Color(0xFFB94A48), fontWeight = FontWeight.Bold)
                    }
                    Text("Paid " + money(sale.amountPaidMinor) + " of " + money(sale.totalMinor), fontSize = 11.sp, color = SalesMuted)
                    Button(onClick = {
                        repaymentSale = sale
                        repaymentAmount = ""
                        repaymentMethod = "CASH"
                    }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = SalesNavy), shape = RoundedCornerShape(10.dp)) {
                        Text("Record repayment")
                    }
                }
            }
        }
        item { Text("RECENT CREDIT REPAYMENTS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SalesMuted, letterSpacing = 1.2.sp) }
        if (creditPayments.isEmpty()) item { Text("No credit repayments recorded yet.", color = SalesMuted, fontSize = 12.sp) }
        else items(creditPayments.take(10), key = { "payment-" + it.id }) { paymentRecord ->
            Surface(color = Color.White, shape = RoundedCornerShape(11.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (paymentRecord.paymentMethod == "CASH") "Cash repayment" else "EcoCash repayment", fontWeight = FontWeight.SemiBold, color = SalesInk)
                        Text(SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(paymentRecord.createdAt)), fontSize = 11.sp, color = SalesMuted)
                    }
                    Text(money(paymentRecord.amountMinor), fontWeight = FontWeight.Bold, color = SalesInk)
                }
            }
        }
    }

    if (repaymentSale != null) AlertDialog(
        onDismissRequest = { if (!busy) repaymentSale = null },
        title = { Text("Record credit repayment", fontWeight = FontWeight.Bold) },
        text = {
            val selectedSale = repaymentSale!!
            val balance = (selectedSale.totalMinor - selectedSale.amountPaidMinor).coerceAtLeast(0L)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(selectedSale.customerName ?: "Customer", fontWeight = FontWeight.SemiBold)
                Text("Outstanding balance: " + money(balance), color = Color(0xFFB94A48), fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = repaymentAmount,
                    onValueChange = { value -> if (value.matches(Regex("^\\d*(\\.\\d{0,2})?$"))) repaymentAmount = value },
                    label = { Text("Amount received ($)") },
                    placeholder = { Text("e.g. 5.00") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Payment method", fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = repaymentMethod == "CASH", onClick = { repaymentMethod = "CASH" }); Text("Cash")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = repaymentMethod == "ECOCASH", onClick = { repaymentMethod = "ECOCASH" }); Text("EcoCash")
                }
                Text("Partial repayments are allowed. The outstanding balance will update automatically.", fontSize = 12.sp, color = SalesMuted)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val amountMinor = try { BigDecimal(repaymentAmount).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact() } catch (_: Exception) { 0L }
                val target = repaymentSale!!
                busy = true
                scope.launch {
                    try {
                        dao.recordCreditPayment(target.id, shop.id, amountMinor, repaymentMethod, UUID.randomUUID().toString(), System.currentTimeMillis())
                        message = "Repayment saved successfully."
                        repaymentSale = null
                        repaymentAmount = ""
                    } catch (e: Exception) {
                        message = "Repayment not saved: " + (e.message ?: "Please check the amount and try again.")
                    } finally { busy = false }
                }
            }) { Text(if (busy) "Saving…" else "Save repayment") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { repaymentSale = null }) { Text("Cancel") } }
    )

    if (priceProduct != null) AlertDialog(
        onDismissRequest = { priceProduct = null },
        title = { Text("Set selling price") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(priceProduct!!.name, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = { value -> if (value.matches(Regex("^\\d*(\\.\\d{0,2})?$"))) priceInput = value },
                    label = { Text("Selling price ($)") },
                    placeholder = { Text("e.g. 1.50") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("This changes the selling price only. Stock quantity is not affected.", fontSize = 12.sp, color = SalesMuted)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val minor = try { BigDecimal(priceInput).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact() } catch (_: Exception) { 0L }
                if (minor > 0L) {
                    val target = priceProduct!!
                    scope.launch {
                        try {
                            dao.updateSellingPrice(target.id, minor, System.currentTimeMillis())
                            message = "Price updated for " + target.name
                            priceProduct = null
                        } catch (e: Exception) { message = "Price not updated: " + (e.message ?: "Please try again.") }
                    }
                } else message = "Enter a valid price greater than $0.00."
            }) { Text("Save price") }
        },
        dismissButton = { TextButton(onClick = { priceProduct = null }) { Text("Cancel") } }
    )

    if (checkoutOpen) AlertDialog(
        onDismissRequest = { if (!busy) checkoutOpen = false },
        title = { Text("Complete sale", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Amount due: " + money(total), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Payment method", fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = payment == "CASH", onClick = { payment = "CASH" }); Text("Cash")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = payment == "ECOCASH", onClick = { payment = "ECOCASH" }); Text("EcoCash")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = payment == "CREDIT", onClick = { payment = "CREDIT" }); Text("Credit (unpaid)")
                }
                if (payment == "CREDIT") OutlinedTextField(
                    value = customerName, onValueChange = { customerName = it },
                    label = { Text("Customer name") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Text(if (payment == "CREDIT") "This sale will be recorded as outstanding credit. Stock is deducted immediately." else "Confirming saves the sale and deducts the sold quantities from stock.", fontSize = 12.sp, color = SalesMuted)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (payment != "CREDIT" || customerName.isNotBlank()), onClick = {
                busy = true
                scope.launch {
                    try {
                        dao.recordSale(shop.id, payment, cartProducts.map { SaleCartLine(it.first.id, it.second) },
                            UUID.randomUUID().toString(), System.currentTimeMillis(), customerName.takeIf { payment == "CREDIT" })
                        cart = emptyMap()
                        customerName = ""
                        payment = "CASH"
                        message = "Sale saved successfully."
                        checkoutOpen = false
                    } catch (e: Exception) {
                        message = "Sale not saved: " + (e.message ?: "Stock was not changed.")
                    } finally { busy = false }
                }
            }) { Text(if (busy) "Saving…" else "Confirm sale") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { checkoutOpen = false }) { Text("Cancel") } }
    )
}

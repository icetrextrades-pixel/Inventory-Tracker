package zw.co.mutowei.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import zw.co.mutowei.app.data.ProductEntity
import zw.co.mutowei.app.data.Shop
import zw.co.mutowei.app.data.StockDao
import zw.co.mutowei.app.data.StockImportLine
import java.time.LocalDate

private data class ParsedStockUpdate(
    val updateId: String,
    val shopId: String,
    val effectiveDate: String,
    val lines: List<StockImportLine>
)

private fun parseStockUpdateCode(raw: String): ParsedStockUpdate {
    val rows = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    require(rows.size >= 6) { "The update code is incomplete." }
    require(rows[0] == "MUTOWEI-STOCK-UPDATE|2") { "This is not a recognised Mutowei stock update code." }
    val shop = rows.getOrNull(1)?.split("|")
    val date = rows.getOrNull(2)?.split("|")
    val id = rows.getOrNull(3)?.split("|")
    require(shop != null && shop.size == 2 && shop[0] == "SHOP") { "Missing shop identifier." }
    require(date != null && date.size == 2 && date[0] == "DATE") { "Missing effective date." }
    require(id != null && id.size == 2 && id[0] == "ID" && id[1].matches(Regex("[A-Za-z0-9._-]{6,80}"))) { "Invalid update ID." }
    LocalDate.parse(date[1])
    val invoice = rows.getOrNull(4)?.split("|")
    require(invoice != null && invoice.size == 3 && invoice[0] == "INVOICE") { "Missing receipt reference." }
    val lines = rows.drop(5).map { row ->
        val parts = row.split("|")
        require(parts.size == 6 && parts[0] == "ITEM") { "Invalid item row: $row" }
        val name = parts[1].trim()
        val opening = parts[2].toIntOrNull()
        val received = parts[3].toIntOrNull()
        require(name.isNotBlank() && opening != null && opening >= 0 && received != null && received >= 0) { "Invalid item name or quantity: $row" }
        StockImportLine(name, opening, received, parts[4].trim().ifBlank { "units" }, parts[5].trim().ifBlank { "Imported" })
    }
    require(lines.isNotEmpty()) { "No stock items were found in the code." }
    require(lines.map { it.productName.lowercase() }.distinct().size == lines.size) { "The code contains duplicate product names." }
    return ParsedStockUpdate(id[1], shop[1], date[1], lines)
}

@Composable
fun StockUpdateDialog(
    shop: Shop,
    products: List<ProductEntity>,
    dao: StockDao,
    onDismiss: () -> Unit,
    onApplied: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val parsed = remember(code, shop) {
        runCatching { parseStockUpdateCode(code) }.getOrNull()
    }
    val parseError = remember(code, shop) {
        if (code.isBlank()) null else runCatching { parseStockUpdateCode(code) }.exceptionOrNull()?.message
    }
    val shopMatches = parsed?.shopId == shop.id
    val previewRows = parsed?.lines.orEmpty().map { line ->
        val existing = products.firstOrNull { it.name.equals(line.productName, ignoreCase = true) }
        Triple(line, existing?.quantityOnHand, existing != null)
    }

    AlertDialog(
        onDismissRequest = { if (!applying) onDismiss() },
        title = { Text(if (review) "Review stock update" else "Update stock", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!review) {
                    Text("Paste the Stock Update Code prepared for this shop. Nothing changes until you review and apply it.", color = Color(0xFF667085))
                    if (shop == Shop.BIZZY) {
                        OutlinedButton(onClick = {
                            code = context.assets.open("bizzy-stock-update-2026-12-08.txt").bufferedReader().use { it.readText() }
                            error = null
                        }) { Text("Load 8 Dec Bizzy baseline") }
                    }
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it; error = null },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 260.dp),
                        label = { Text("Stock Update Code") },
                        placeholder = { Text("MUTOWEI-STOCK-UPDATE|2") },
                        minLines = 6
                    )
                    if (parseError != null) Text(parseError, color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall)
                    if (parsed != null && !shopMatches) Text("This code is for a different shop. Select the matching shop first.", color = Color(0xFFB42318))
                    if (parsed != null && shopMatches) {
                        Text("${parsed.lines.size} products · effective ${parsed.effectiveDate} · invoice 332/8985", fontWeight = FontWeight.SemiBold)
                        Text("Press Review to inspect every quantity before applying.", color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                    }
                    if (error != null) Text(error!!, color = Color(0xFFB42318))
                } else {
                    Text("${parsed!!.effectiveDate} · ${shop.displayName}", fontWeight = FontWeight.SemiBold)
                    Text("Existing products will be set to the new count. Missing products will be created with no selling price set.", color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(previewRows) { (line, oldQuantity, exists) ->
                            Surface(color = Color(0xFFF7F7F5), shape = MaterialTheme.shapes.medium) {
                                Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) {
                                        Text(line.productName, fontWeight = FontWeight.SemiBold)
                                        Text(if (exists) "Opening: ${line.openingQuantity} · Received: ${line.receivedQuantity} · Current: $oldQuantity" else "Opening: ${line.openingQuantity} · Received: ${line.receivedQuantity} · ${line.category} · ${line.baseUnit}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                    }
                                    Text(line.totalQuantity.toString(), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    if (error != null) Text(error!!, color = Color(0xFFB42318))
                }
            }
        },
        confirmButton = {
            if (!review) {
                TextButton(enabled = parsed != null && shopMatches && !applying, onClick = { review = true; error = null }) { Text("Review update") }
            } else {
                TextButton(enabled = !applying, onClick = {
                    val update = parsed ?: return@TextButton
                    applying = true
                    error = null
                    scope.launch {
                        try {
                            dao.applyStocktakeUpdate(shop.id, update.updateId, update.effectiveDate, update.lines, System.currentTimeMillis())
                            applying = false
                            onApplied()
                        } catch (e: Exception) {
                            applying = false
                            error = e.message ?: "The stock update could not be applied."
                        }
                    }
                }) { Text(if (applying) "Applying…" else "Apply update") }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (review) { review = false; error = null } else onDismiss()
            }, enabled = !applying) { Text(if (review) "Back" else "Cancel") }
        }
    )
}

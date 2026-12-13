package zw.co.mutowei.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(
    tableName = "products",
    indices = [Index(value = ["shopId", "name"], unique = true)]
)
data class ProductEntity(
    @PrimaryKey val id: String,
    val shopId: String,
    val name: String,
    val baseUnit: String,
    val category: String,
    val sellingPriceMinor: Long,
    val lowStockThreshold: Int?,
    val quantityOnHand: Int = 0,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(tableName = "product_packages", indices = [Index("productId")])
data class ProductPackageEntity(
    @PrimaryKey val id: String,
    val productId: String,
    val packageName: String,
    val unitsPerPackage: Int,
    val createdAt: Long
)

@Entity(tableName = "stock_movements", indices = [Index("shopId"), Index("productId"), Index("createdAt")])
data class StockMovementEntity(
    @PrimaryKey val id: String,
    val shopId: String,
    val productId: String,
    val movementType: String,
    val quantityDelta: Int,
    val reason: String?,
    val reference: String?,
    val createdAt: Long,
    val syncState: String = "PENDING"
)

@Entity(tableName = "sync_queue", indices = [Index("state"), Index("createdAt")])
data class SyncQueueEntity(
    @PrimaryKey val transactionId: String,
    val shopId: String,
    val operation: String,
    val payloadJson: String,
    val createdAt: Long,
    val state: String = "PENDING",
    val attempts: Int = 0
)


@Entity(tableName = "sales", indices = [Index("shopId"), Index("createdAt")])
data class SaleEntity(
    @PrimaryKey val id: String,
    val shopId: String,
    val totalMinor: Long,
    val paymentMethod: String,
    val createdAt: Long,
    val customerName: String? = null,
    @ColumnInfo(defaultValue = "0") val amountPaidMinor: Long = 0L
)

@Entity(tableName = "sale_lines", indices = [Index("saleId"), Index("productId")])
data class SaleLineEntity(
    @PrimaryKey val id: String,
    val saleId: String,
    val productId: String,
    val productName: String,
    val quantity: Int,
    val unitPriceMinor: Long,
    val lineTotalMinor: Long
)


@Entity(tableName = "credit_payments", indices = [Index("saleId"), Index("shopId"), Index("createdAt")])
data class CreditPaymentEntity(
    @PrimaryKey val id: String,
    val saleId: String,
    val shopId: String,
    val amountMinor: Long,
    val paymentMethod: String,
    val createdAt: Long
)

data class SaleCartLine(val productId: String, val quantity: Int)

@Entity(tableName = "stock_imports", indices = [Index("shopId"), Index("appliedAt")])
data class StockImportEntity(
    @PrimaryKey val updateId: String,
    val shopId: String,
    val effectiveDate: String,
    val appliedAt: Long
)

data class StockImportLine(val productName: String, val openingQuantity: Int, val receivedQuantity: Int, val baseUnit: String, val category: String) { val totalQuantity: Int get() = openingQuantity + receivedQuantity }

@Dao
interface StockDao {
    @Query("SELECT * FROM products WHERE id = :productId LIMIT 1")
    suspend fun getProduct(productId: String): ProductEntity?


    @Query("SELECT * FROM products WHERE shopId = :shopId AND archived = 0 AND name = :name COLLATE NOCASE LIMIT 1")
    suspend fun getProductByName(shopId: String, name: String): ProductEntity?

    @Query("SELECT * FROM stock_imports WHERE updateId = :updateId LIMIT 1")
    suspend fun getStockImport(updateId: String): StockImportEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStockImport(record: StockImportEntity)

    @Query("UPDATE products SET quantityOnHand = :quantity, updatedAt = :updatedAt WHERE id = :productId")
    suspend fun setQuantity(productId: String, quantity: Int, updatedAt: Long): Int

    @Transaction
    suspend fun applyStocktakeUpdate(shopId: String, updateId: String, effectiveDate: String, lines: List<StockImportLine>, appliedAt: Long) {
        require(updateId.isNotBlank() && effectiveDate.isNotBlank() && lines.isNotEmpty()) { "Invalid stock update" }
        check(getStockImport(updateId) == null) { "This stock update has already been applied" }
        require(lines.map { it.productName.trim().lowercase() }.distinct().size == lines.size) { "Duplicate product in update code" }
        require(lines.all { it.productName.isNotBlank() && it.openingQuantity >= 0 && it.receivedQuantity >= 0 }) { "Invalid product or quantity" }
        val matched = lines.map { line ->
            val existing = getProductByName(shopId, line.productName.trim())
            val product = existing ?: ProductEntity(
                id = UUID.randomUUID().toString(), shopId = shopId, name = line.productName.trim(),
                baseUnit = line.baseUnit.ifBlank { "units" }, category = line.category.ifBlank { "Imported" },
                sellingPriceMinor = 0L, lowStockThreshold = null, quantityOnHand = 0, updatedAt = appliedAt
            ).also { insertProduct(it) }
            product to line
        }
        matched.forEach { (product, line) ->
            val newQuantity = line.totalQuantity
            val delta = newQuantity - product.quantityOnHand
            val changed = setQuantity(product.id, newQuantity, appliedAt)
            check(changed == 1) { "Could not update " + product.name }
            if (line.openingQuantity > 0) {
                val openingId = UUID.randomUUID().toString()
                insertMovement(StockMovementEntity(openingId, shopId, product.id, "OPENING", line.openingQuantity, "Opening stock as at " + effectiveDate, updateId, appliedAt))
                enqueue(SyncQueueEntity(UUID.randomUUID().toString(), shopId, "STOCK_MOVEMENT", """{"movementId":"$openingId","productId":"${product.id}","delta":${line.openingQuantity},"movementType":"OPENING","updateId":"$updateId"}""", appliedAt))
            }
            if (line.receivedQuantity > 0) {
                val receiveId = UUID.randomUUID().toString()
                insertMovement(StockMovementEntity(receiveId, shopId, product.id, "RECEIVE", line.receivedQuantity, "N. Richards invoice 332/8985 · received " + effectiveDate, updateId, appliedAt))
                enqueue(SyncQueueEntity(UUID.randomUUID().toString(), shopId, "STOCK_MOVEMENT", """{"movementId":"$receiveId","productId":"${product.id}","delta":${line.receivedQuantity},"movementType":"RECEIVE","reference":"332/8985","updateId":"$updateId"}""", appliedAt))
            }
            val reconciliationDelta = -product.quantityOnHand
            if (reconciliationDelta != 0) {
                val movementId = UUID.randomUUID().toString()
                insertMovement(StockMovementEntity(movementId, shopId, product.id, "STOCKTAKE_IMPORT", reconciliationDelta, "Replace pre-baseline local balance · " + updateId, updateId, appliedAt))
                enqueue(SyncQueueEntity(UUID.randomUUID().toString(), shopId, "STOCK_MOVEMENT", """{"movementId":"$movementId","productId":"${product.id}","delta":$reconciliationDelta,"reason":"Replace pre-baseline local balance","updateId":"$updateId"}""", appliedAt))
            }
        }
        insertStockImport(StockImportEntity(updateId, shopId, effectiveDate, appliedAt))
        enqueue(SyncQueueEntity(UUID.randomUUID().toString(), shopId, "STOCKTAKE_IMPORT",
            """{"updateId":"$updateId","effectiveDate":"$effectiveDate","itemCount":${lines.size}}""", appliedAt))
    }

    @Query("UPDATE products SET sellingPriceMinor = :priceMinor, updatedAt = :updatedAt WHERE id = :productId")
    suspend fun updateSellingPrice(productId: String, priceMinor: Long, updatedAt: Long): Int

    @Query("SELECT * FROM sales WHERE shopId = :shopId ORDER BY createdAt DESC LIMIT 100")
    fun observeSales(shopId: String): Flow<List<SaleEntity>>

    @Query("SELECT * FROM sales WHERE id = :saleId LIMIT 1")
    suspend fun getSale(saleId: String): SaleEntity?

    @Query("SELECT * FROM sales WHERE shopId = :shopId AND paymentMethod = 'CREDIT' AND amountPaidMinor < totalMinor ORDER BY createdAt ASC")
    fun observeOutstandingCredits(shopId: String): Flow<List<SaleEntity>>

    @Query("SELECT * FROM credit_payments WHERE shopId = :shopId ORDER BY createdAt DESC LIMIT 30")
    fun observeCreditPayments(shopId: String): Flow<List<CreditPaymentEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCreditPayment(payment: CreditPaymentEntity)

    @Query("UPDATE sales SET amountPaidMinor = amountPaidMinor + :amountMinor WHERE id = :saleId AND shopId = :shopId AND paymentMethod = 'CREDIT' AND amountPaidMinor + :amountMinor <= totalMinor")
    suspend fun increaseSalePaidAmount(saleId: String, shopId: String, amountMinor: Long): Int

    @Query("SELECT * FROM sale_lines WHERE saleId = :saleId ORDER BY productName COLLATE NOCASE")
    suspend fun getSaleLines(saleId: String): List<SaleLineEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSale(sale: SaleEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSaleLines(lines: List<SaleLineEntity>)

    @Query("SELECT * FROM products WHERE shopId = :shopId AND archived = 0 ORDER BY name COLLATE NOCASE")
    fun observeProducts(shopId: String): Flow<List<ProductEntity>>

    @Query("SELECT * FROM stock_movements WHERE shopId = :shopId ORDER BY createdAt DESC")
    fun observeMovements(shopId: String): Flow<List<StockMovementEntity>>

    @Query("SELECT * FROM product_packages WHERE productId = :productId ORDER BY packageName COLLATE NOCASE")
    fun observePackages(productId: String): Flow<List<ProductPackageEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPackage(productPackage: ProductPackageEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertProduct(product: ProductEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertProductIfMissing(product: ProductEntity): Long

    @Transaction
    suspend fun seedAuditProduct(
        product: ProductEntity,
        movement: StockMovementEntity?,
        queueItem: SyncQueueEntity?
    ) {
        val insertedRowId = insertProductIfMissing(product)
        if (insertedRowId != -1L && movement != null && queueItem != null) {
            insertMovement(movement)
            enqueue(queueItem)
        }
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMovement(movement: StockMovementEntity)

    @Query("UPDATE products SET quantityOnHand = quantityOnHand + :delta, updatedAt = :updatedAt WHERE id = :productId AND quantityOnHand + :delta >= 0")
    suspend fun changeQuantity(productId: String, delta: Int, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun enqueue(operation: SyncQueueEntity)

    @Transaction
    suspend fun recordSale(shopId: String, paymentMethod: String, cart: List<SaleCartLine>, saleId: String, createdAt: Long, customerName: String? = null) {
        require(paymentMethod == "CASH" || paymentMethod == "ECOCASH" || paymentMethod == "CREDIT") { "Unsupported payment method" }
        require(cart.isNotEmpty()) { "Cart is empty" }
        require(cart.all { it.quantity > 0 }) { "Invalid sale quantity" }
        require(cart.map { it.productId }.distinct().size == cart.size) { "Duplicate cart item" }
        val products = cart.map { line ->
            val product = getProduct(line.productId) ?: error("Product no longer exists")
            check(product.shopId == shopId && !product.archived) { "Product belongs to another shop" }
            check(product.sellingPriceMinor > 0L) { "Selling price is not set for ${product.name}" }
            check(product.quantityOnHand >= line.quantity) { "Not enough stock for ${product.name}" }
            product to line.quantity
        }
        if (paymentMethod == "CREDIT") require(!customerName.isNullOrBlank()) { "Customer name is required for a credit sale" }
        val total = products.sumOf { (product, qty) -> product.sellingPriceMinor * qty }
        val amountPaid = if (paymentMethod == "CREDIT") 0L else total
        insertSale(SaleEntity(saleId, shopId, total, paymentMethod, createdAt, customerName?.trim()?.takeIf { paymentMethod == "CREDIT" }, amountPaid))
        insertSaleLines(products.map { (product, qty) ->
            SaleLineEntity(UUID.randomUUID().toString(), saleId, product.id, product.name, qty,
                product.sellingPriceMinor, product.sellingPriceMinor * qty)
        })
        products.forEach { (product, qty) ->
            val movementId = UUID.randomUUID().toString()
            val delta = -qty
            val updated = changeQuantity(product.id, delta, createdAt)
            check(updated == 1) { "Stock changed during checkout for ${product.name}" }
            insertMovement(StockMovementEntity(movementId, shopId, product.id, "SALE", delta,
                "Sale $saleId", saleId, createdAt))
            enqueue(SyncQueueEntity(UUID.randomUUID().toString(), shopId, "STOCK_MOVEMENT",
                """{"movementId":"$movementId","productId":"${product.id}","delta":$delta,"saleId":"$saleId"}""", createdAt))
        }
        enqueue(SyncQueueEntity(UUID.randomUUID().toString(), shopId, "SALE",
            """{"saleId":"$saleId","totalMinor":$total,"paymentMethod":"$paymentMethod"}""", createdAt))
    }

    @Transaction
    suspend fun recordCreditPayment(
        saleId: String,
        shopId: String,
        amountMinor: Long,
        paymentMethod: String,
        paymentId: String,
        createdAt: Long
    ) {
        require(amountMinor > 0L) { "Repayment must be greater than $0.00" }
        require(paymentMethod == "CASH" || paymentMethod == "ECOCASH") { "Choose Cash or EcoCash" }
        val sale = getSale(saleId) ?: error("Credit sale not found")
        check(sale.shopId == shopId && sale.paymentMethod == "CREDIT") { "Credit sale does not belong to this shop" }
        val outstanding = (sale.totalMinor - sale.amountPaidMinor).coerceAtLeast(0L)
        check(outstanding > 0L) { "This credit has already been fully paid" }
        require(amountMinor <= outstanding) { "Repayment exceeds the outstanding balance" }
        val updated = increaseSalePaidAmount(saleId, shopId, amountMinor)
        check(updated == 1) { "Credit balance changed. Refresh and try again." }
        insertCreditPayment(CreditPaymentEntity(paymentId, saleId, shopId, amountMinor, paymentMethod, createdAt))
        enqueue(SyncQueueEntity(
            UUID.randomUUID().toString(), shopId, "CREDIT_PAYMENT",
            """{"paymentId":"$paymentId","saleId":"$saleId","amountMinor":$amountMinor,"paymentMethod":"$paymentMethod"}""",
            createdAt
        ))
    }

    @Transaction
    suspend fun recordMovement(movement: StockMovementEntity, queueItem: SyncQueueEntity) {
        val updated = changeQuantity(movement.productId, movement.quantityDelta, movement.createdAt)
        check(updated == 1) { "Stock cannot go below zero or product no longer exists" }
        insertMovement(movement)
        enqueue(queueItem)
    }
}

@Database(
    entities = [ProductEntity::class, ProductPackageEntity::class, StockMovementEntity::class, SyncQueueEntity::class, SaleEntity::class, SaleLineEntity::class, StockImportEntity::class, CreditPaymentEntity::class],
    version = 7,
    exportSchema = false
)
abstract class MutoweiDatabase : RoomDatabase() {
    abstract fun stockDao(): StockDao
}

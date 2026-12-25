package com.sextant.app.nsh

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import com.sextant.app.data.*
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NshLedgerTest {
  private val context get() = RuntimeEnvironment.getApplication()
  private lateinit var repo: SextantRepository
  private lateinit var ledger: NshLedger
  private val json = Json { encodeDefaults = true }

  @Before fun create() {
    clear()
    repo = SextantRepository(context)
    ledger = NshLedger(repo)
  }

  @After fun clear() {
    SextantDatabase.closeForTests()
    context.deleteDatabase("sextant.db")
  }

  private suspend fun book(): BackupDocument = json.decodeFromString(
    requireNotNull(ledger.call("""{"op":"read"}""")))
  private suspend fun write(op: String, entry: BackupTransaction) {
    ledger.call("""{"op":"$op","remember":false,"entry":${json.encodeToString(entry)}}""")
  }

  @Test fun oldLedgerAndNshChangesAreVisibleInBothDirectionsWithoutExposingPrivateSettings() = runBlocking {
    val now = System.currentTimeMillis()
    repo.addTransaction(TransactionType.Income, 12501, null, null, "原账本", now)
    repo.database.appSettingDao().upsert(AppSettingEntity("private_test_setting", "test"))
    val first = book()
    assertEquals("原账本", first.transactions.single().description)
    assertFalse(first.settings.any { it.key == "private_test_setting" })
    val method = first.paymentMethods.first { it.isActive }
    val category = first.categories.first { it.isActive && it.type == "expense" && it.includeInSpending }
    val id = UUID.randomUUID().toString()
    val entry = BackupTransaction(id, category.id, method.id, 2650, "expense", "午餐", now, now, now)
    write("add", entry)
    assertEquals(2650L, repo.findTransaction(id)!!.transaction.amountCents)
    assertEquals(method.id, repo.loadLastPaymentMethodId())
    assertTrue(runCatching { write("add", entry) }.isFailure)
    val earlier = book().transactions.single { it.id == id }
    write("edit", earlier.copy(description = "午餐和咖啡", amountCents = 3150))
    val latest = book().transactions.single { it.id == id }
    assertEquals(3150L, latest.amountCents)
    assertTrue(runCatching { write("edit", earlier.copy(updatedAt = earlier.updatedAt - 1)) }.isFailure)
    assertTrue(runCatching { ledger.call("""{"op":"delete","id":"$id","expected":0}""") }.isFailure)
    ledger.call("""{"op":"delete","id":"$id","expected":${latest.updatedAt}}""")
    assertNull(repo.findTransaction(id))
    ledger.call("""{"op":"restore","id":"$id"}""")
    assertEquals(latest, book().transactions.single { it.id == id })
    assertTrue(runCatching { ledger.call("""{"op":"restore","id":"$id"}""") }.isFailure)
    assertEquals(2, book().transactions.size)
    ledger.call("""{"op":"theme","theme":"dark"}""")
    assertEquals(ThemePreference.Dark, repo.loadThemePreference())
    assertEquals("dark", book().settings.single { it.key == "theme_preference" }.value)
    Unit
  }

  @Test fun commandsPreserveCategoryRelationshipsAndPaymentLinksAcrossARealBackupRoundTrip() = runBlocking {
    val now = System.currentTimeMillis()
    val month = monthRangeOf(now).first
    ledger.call("""{"op":"category","create":true,"item":{"id":"new","type":"expense","name":"外出","color":-12237499,
      "isBuiltIn":false,"includeInSpending":true,"isActive":true,"createdAt":$now,"parentCategoryId":null}}""")
    val cat = book().categories.single { it.name == "外出" }
    val method = book().paymentMethods.first { it.isActive }
    val recurring = BackupRecurringExpense(id = UUID.randomUUID().toString(), name = "通勤", amountCents = 3000,
      cycle = "monthly", customDays = null, anchorDate = month, categoryId = cat.id, paymentMethodId = method.id,
      endedAt = null, isActive = true, note = "公交", createdAt = now, updatedAt = now)
    ledger.call("""{"op":"plan","create":true,"item":${json.encodeToString(recurring)}}""")
    ledger.call("""{"op":"budget","rule":{"startMonth":$month,"categoryId":"${cat.id}","onlyThisMonth":true,"amountCents":10000}}""")
    val saved = book()
    assertEquals("通勤", saved.recurringExpenses.single().name)
    assertEquals(10000L, saved.budgetRules.single { it.categoryId == cat.id }.amountCents)
    val backup = repo.exportBackup()
    ledger.call("""{"op":"remove","collection":"plan","id":"${saved.recurringExpenses.single().id}"}""")
    assertTrue(book().recurringExpenses.isEmpty())
    repo.restoreBackup(backup)
    assertEquals(saved.recurringExpenses, book().recurringExpenses)
    assertEquals(saved.budgetRules, book().budgetRules)
    Unit
  }

  @Test fun invalidAmountAndUnknownCategoryCannotCreateAPartialRow() = runBlocking {
    val now = System.currentTimeMillis()
    val entry = BackupTransaction(UUID.randomUUID().toString(), null, null, 0, "expense", "", now, now, now)
    assertTrue(runCatching { write("add", entry) }.isFailure)
    assertTrue(runCatching { write("add", entry.copy(categoryId = "absent", amountCents = 200)) }.isFailure)
    assertTrue(book().transactions.isEmpty())
    Unit
  }

  @Test fun clipboardBackupCanOnlyRestoreTheReviewedDocument() = runBlocking {
    val coordinator = BackupCoordinator(context, repo, this)
    val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
    val sample = checkNotNull(javaClass.getResourceAsStream("/sextant-v5.json")).bufferedReader().use { it.readText() }
    val document = BackupCodec.decodeAndValidate(sample)
    suspend fun result() = withTimeout(10_000) { coordinator.state.first { !it.isBusy } }
    repo.addTransaction(TransactionType.Income, 12501, null, null, "原账本", System.currentTimeMillis())
    val valid = ClipData.newPlainText("备份", sample)
    clipboard.setPrimaryClip(valid)
    coordinator.inspectClipboard()
    assertEquals(document.summary(), result().preview?.summary)
    assertEquals("原账本", book().transactions.single().description)
    coordinator.dismissPreview()
    coordinator.confirmRestore()
    assertEquals("原账本", book().transactions.single().description)

    for (invalid in listOf(
      ClipData.newPlainText("其他内容", "unrelated-private-text"),
      ClipData.newRawUri("文件", Uri.parse("content://unknown/backup")),
      ClipData.newPlainText("截断的备份", sample.take(50)),
    )) {
      clipboard.setPrimaryClip(invalid)
      coordinator.inspectClipboard()
      val state = result()
      assertNull(state.preview)
      assertTrue(state.outcome is BackupOutcome.PreviewFailed)
      coordinator.confirmRestore()
      assertEquals("原账本", book().transactions.single().description)
    }
    clipboard.setPrimaryClip(valid)
    coordinator.inspectClipboard()
    assertEquals(document.exportedAt, result().preview?.exportedAt)
    clipboard.setPrimaryClip(ClipData.newPlainText("其他备份", repo.exportBackup()))
    coordinator.confirmRestore()
    assertTrue(result().outcome is BackupOutcome.RestoreSucceeded)
    assertEquals(document.transactions.associateBy { it.id }, book().transactions.associateBy { it.id })
    Unit
  }

  @Test fun sharedV5BackupPreservesAutomaticKindsAndLinkedRecordsInRoomAndNsh() = runBlocking {
    val text = checkNotNull(javaClass.getResourceAsStream("/sextant-v5.json")).bufferedReader().use { it.readText() }
    val expected = BackupCodec.decodeAndValidate(text)
    repo.restoreBackup(text)
    val privateSettings = expected.copy(settings = listOf(BackupSetting("agent_operation_123", "1")))
    assertTrue(runCatching { repo.restoreBackup(BackupCodec.encode(privateSettings)) }.exceptionOrNull() is BackupException)
    val snapshot = book()
    val exported = BackupCodec.decodeAndValidate(repo.exportBackup())
    for (actual in listOf(snapshot, exported)) {
      assertEquals(expected.transactions.associateBy { it.id }, actual.transactions.associateBy { it.id })
      assertEquals(expected.categories, actual.categories)
      assertEquals(expected.paymentMethods, actual.paymentMethods)
      assertEquals(expected.recurringExpenses, actual.recurringExpenses)
      assertEquals(expected.budgetRules, actual.budgetRules)
      assertEquals(expected.merchantCategoryRules, actual.merchantCategoryRules)
      assertEquals(expected.settings, actual.settings)
    }
  }
}

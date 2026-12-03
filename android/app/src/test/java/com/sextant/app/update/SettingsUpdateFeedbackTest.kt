package com.sextant.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUpdateFeedbackTest {
  @Test fun manualResultIsVisibleOnlyDuringTheSettingsVisitThatRequestedIt() {
    val result = UpdateState(message = "当前已是最新版本", feedbackVisit = "first")
    assertEquals(result.message, result.feedbackFor("first").message)
    assertNull(result.feedbackFor(null).message)
    assertNull(result.feedbackFor("second").message)
  }

  @Test fun lateReleaseRemainsAvailableWithoutOpeningAStaleDialog() {
    val release = AppRelease("1.0.1", 10001, "", "https://example.com/app.apk", 256, null, null)
    val result = UpdateState(release = release, showDialog = true, feedbackVisit = "first")
    assertEquals(release, result.feedbackFor("second").release)
    assertTrue(result.feedbackFor("first").showDialog)
    assertFalse(result.feedbackFor(null).showDialog)
    assertFalse(result.feedbackFor("second").showDialog)
  }

  @Test fun globalUpdateFeedbackIsVisibleOnEveryPage() {
    val result = UpdateState(message = "下载失败")
    assertEquals(result, result.feedbackFor(null))
    assertEquals(result, result.feedbackFor("first"))
  }
}

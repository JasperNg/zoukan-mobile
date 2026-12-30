package eu.kanade.presentation.webview

import cafe.adriel.voyager.core.stack.mutableStateStackOf
import com.kevinnzou.web.WebContent
import com.kevinnzou.web.WebViewNavigator
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class WebViewWindowTest {
    @Test
    fun `background history and closed popup callbacks stay with their windows`() = runTest {
        val parent = WebViewWindow(WebContent.Url("https://parent.example"), WebViewNavigator(this))
        val popup = WebViewWindow(WebContent.NavigatorOnly, WebViewNavigator(this))
        val stack = mutableStateStackOf(parent)
        stack.push(popup)
        stack.lastItemOrNull?.cookieUrl shouldBe null
        popup.lastUrl = "https://popup.example/page"
        parent.lastUrl = "https://parent.example/next"
        stack.lastItemOrNull?.cookieUrl?.host shouldBe "popup.example"
        stack.pop()
        popup.lastUrl = "about:blank"
        stack.lastItemOrNull?.lastUrl shouldBe "https://parent.example/next"
        stack.lastItemOrNull?.cookieUrl?.host shouldBe "parent.example"
    }

    @Test
    fun `only HTTP pages have a cookie target`() = runTest {
        val window = WebViewWindow(WebContent.Url("http://example.org"), WebViewNavigator(this))
        window.cookieUrl?.host shouldBe "example.org"
        for (url in listOf("about:blank", "file:///test", "data:text/plain,hello", "https://", "")) {
            window.lastUrl = url
            window.cookieUrl shouldBe null
        }
    }
}

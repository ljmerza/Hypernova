package android.webkit

/** Stand-ins for two classes whose constructors Android keeps inside this package, for ui/web/PageBindingTest. */
class RecordingSslHandler : SslErrorHandler() {
    var went: Boolean? = null
    override fun proceed() { went = true }
    override fun cancel() { went = false }
}

class CodedResourceError(private val code: Int) : WebResourceError() {
    override fun getErrorCode() = code
    override fun getDescription(): CharSequence = "x"
}

// Derived from RikkaApps/Shizuku, Apache-2.0. See assets/licenses/Shizuku-Apache-2.0.txt.
// Modified for OmniQuest local-only wireless debugging.
package moe.shizuku.manager.adb

@Suppress("NOTHING_TO_INLINE")
inline fun adbError(message: Any): Nothing = throw AdbException(message.toString())

open class AdbException : Exception {

    constructor(message: String, cause: Throwable?) : super(message, cause)
    constructor(message: String) : super(message)
    constructor(cause: Throwable) : super(cause)
    constructor()
}

class AdbInvalidPairingCodeException : AdbException("配对码错误或已过期，请核对系统显示的六位配对码后重试")

class AdbKeyException(cause: Throwable) : AdbException(cause)

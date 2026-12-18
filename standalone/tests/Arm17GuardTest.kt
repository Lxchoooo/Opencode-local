package ai.opencode.app.local

fun main() {
    val slot = "p123456789012345678a1"
    val name = "${Arm17Guard.BASE}.$slot"
    val cert = "a".repeat(64)
    val app = "b".repeat(64)
    val test = "c".repeat(64)
    val good = Arm17Guard.Evidence("ARM17_OFFLINE_ONCE", Arm17Guard.CASE, name, "$name.test",
        37, "arm64-v8a", true, true, true, true, cert, cert, app, test)
    fun verify(e: Arm17Guard.Evidence) = Arm17Guard.verify(e, slot, cert, app, test)
    verify(good)
    val bad = listOf(good.copy(optIn = null), good.copy(method = "another"), good.copy(app = Arm17Guard.BASE),
        good.copy(test = name), good.copy(sdk = 35), good.copy(abi = "x86_64"), good.copy(physical = false),
        good.copy(isolated = false), good.copy(fresh = false), good.copy(offline = false),
        good.copy(appSigner = app), good.copy(testSigner = test), good.copy(appHash = test),
        good.copy(testHash = app), good.copy(appSigner = app, testSigner = app))
    for (value in bad) check(runCatching { verify(value) }.exceptionOrNull() is IllegalArgumentException)
    for (value in listOf(null, "p1a1", "daily", "$slot.test")) {
        check(runCatching { Arm17Guard.verify(good, value, cert, app, test) }.isFailure)
    }
    println("1 accepted synthetic receipt and ${bad.size + 4} rejected")
}

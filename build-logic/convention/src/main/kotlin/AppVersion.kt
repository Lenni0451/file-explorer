/**
 * Turns a release version (from the git tag, without the "v") into Android's version code.
 *
 * Android only installs an update with a code at least as high, so every release must get a higher one than the
 * releases before it, pre-releases included: `1.2.0-alpha1 < 1.2.0-beta1 < 1.2.0-rc1 < 1.2.0 < 1.2.1-beta1`.
 * The code is `major * 1_000_000 + minor * 10_000 + patch * 100 + stage`, where the stage is 1 to 29 for
 * alpha 1 to 29, 31 to 59 for beta, 61 to 89 for rc and 99 for the final release.
 */
object AppVersion {
    private val PATTERN = Regex("""(\d{1,4})\.(\d{1,2})\.(\d{1,2})(?:-(alpha|beta|rc)(\d{1,2})?)?""")
    private val STAGE_BASE = mapOf("alpha" to 0, "beta" to 30, "rc" to 60)
    private const val FINAL = 99
    private const val MAX_PRE_RELEASE = 29

    // Google Play's limit; the scheme stays below it up to major version 2099.
    private const val MAX_CODE = 2_100_000_000

    /** Throws an [IllegalArgumentException] that says what a version must look like. */
    fun code(version: String): Int {
        val match = requireNotNull(PATTERN.matchEntire(version)) {
            "The version must look like 1.2.3, or 1.2.3-alpha1, -beta1 or -rc1 for a pre-release, not '$version'"
        }
        val (major, minor, patch, stage, number) = match.destructured
        val stageCode = if (stage.isEmpty()) {
            FINAL
        } else {
            val n = number.ifEmpty { "1" }.toInt()
            require(n in 1..MAX_PRE_RELEASE) { "A pre-release number goes from 1 to $MAX_PRE_RELEASE, not $n in '$version'" }
            STAGE_BASE.getValue(stage) + n
        }
        val code = major.toLong() * 1_000_000 + minor.toInt() * 10_000 + patch.toInt() * 100 + stageCode
        require(code <= MAX_CODE) { "'$version' is too high for a version code" }
        return code.toInt()
    }
}

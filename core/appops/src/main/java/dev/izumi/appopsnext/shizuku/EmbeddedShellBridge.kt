package dev.izumi.appopsnext.shizuku

import dev.izumi.appopsnext.appops.PrivilegedAppOpsGateway
import dev.izumi.appopsnext.appops.command.AppOpMode
import dev.izumi.appopsnext.appops.command.AppOpsCommands
import dev.izumi.appopsnext.appops.command.PackageNameValidator
import dev.izumi.appopsnext.appops.model.ShellCommandResult
import dev.izumi.appopsnext.apps.PackageTimesParser
import dev.izumi.appopsnext.history.AppOpsHistoryOutputExtractor

/**
 * Bridge allowing the host app (OmniQuest) to supply its built-in Shizuku/ADB shell backend
 * to AppOpsNext so permission management works immediately without an external Shizuku app.
 */
interface EmbeddedShellBridge {
    val isConnected: Boolean
    suspend fun execute(command: String): Result<String>
}

object EmbeddedShellBridgeHolder {
    @Volatile
    var bridge: EmbeddedShellBridge? = null
}

internal class EmbeddedShellAppOpsGateway(
    private val bridge: EmbeddedShellBridge,
) : PrivilegedAppOpsGateway {

    private suspend fun runArgs(args: List<String>): ShellCommandResult {
        val cmd = args.joinToString(" ") { shellQuote(it) }
        return bridge.execute(cmd).fold(
            onSuccess = { out ->
                ShellCommandResult(exitCode = 0, stdout = out, stderr = "", timedOut = false)
            },
            onFailure = { err ->
                ShellCommandResult(exitCode = 1, stdout = "", stderr = err.message.orEmpty(), timedOut = false)
            },
        )
    }

    override suspend fun getPackageOps(packageName: String): ShellCommandResult =
        runArgs(AppOpsCommands.getPackageOps(packageName))

    override suspend fun getPackageOp(packageName: String, operationName: String): ShellCommandResult =
        runArgs(AppOpsCommands.getPackageOp(packageName, operationName))

    override suspend fun getUidOps(uid: Int): ShellCommandResult =
        runArgs(AppOpsCommands.getUidOps(uid))

    override suspend fun getUidStates(packageName: String): ShellCommandResult =
        runArgs(AppOpsCommands.getUidStates(packageName))

    override suspend fun getOpStates(operationName: String): ShellCommandResult =
        runArgs(AppOpsCommands.getOpStates(operationName))

    override suspend fun getWatchers(): ShellCommandResult =
        runArgs(AppOpsCommands.getWatchers())

    override suspend fun getHistory(operationName: String): ShellCommandResult {
        val result = runArgs(AppOpsCommands.getHistory(operationName))
        return result.copy(
            stdout = AppOpsHistoryOutputExtractor.extract(
                commandOutput = result.stdout,
                operationName = operationName,
            ),
        )
    }

    override suspend fun getPackagePermissions(packageName: String): ShellCommandResult =
        runArgs(AppOpsCommands.getPackagePermissions(packageName))

    override suspend fun setRevokedCompat(
        userId: Int,
        packageName: String,
        permissionName: String,
        revoked: Boolean,
    ): ShellCommandResult =
        runArgs(
            AppOpsCommands.setRevokedCompat(
                userId = userId,
                packageName = packageName,
                permissionName = permissionName,
                revoked = revoked,
            ),
        )

    override suspend fun setPackageOpMode(
        packageName: String,
        operationName: String,
        mode: AppOpMode,
    ): ShellCommandResult =
        runArgs(
            AppOpsCommands.setPackageOpMode(
                packageName = packageName,
                operationName = operationName,
                mode = mode,
            ),
        )

    override suspend fun setUidOpMode(
        packageName: String,
        operationName: String,
        mode: AppOpMode,
    ): ShellCommandResult =
        runArgs(
            AppOpsCommands.setUidOpMode(
                packageName = packageName,
                operationName = operationName,
                mode = mode,
            ),
        )

    override suspend fun listUsers(): ShellCommandResult =
        runArgs(AppOpsCommands.listUsers())

    override suspend fun getPackageTimes(): ShellCommandResult {
        val result = runArgs(AppOpsCommands.getPackageTimes())
        return result.copy(stdout = PackageTimesParser.compact(result.stdout))
    }

    override suspend fun getProcesses(packageName: String): ShellCommandResult {
        if (!PackageNameValidator.isValid(packageName)) {
            return ShellCommandResult(exitCode = 64, stdout = "", stderr = "invalid package name", timedOut = false)
        }
        return ShellCommandResult(exitCode = 0, stdout = "", stderr = "", timedOut = false)
    }

    override suspend fun listPackagesForUser(userId: Int): ShellCommandResult =
        runArgs(AppOpsCommands.listPackagesForUser(userId))

    override suspend fun getPackageOpsForUser(userId: Int, packageName: String): ShellCommandResult =
        runArgs(AppOpsCommands.getPackageOpsForUser(userId, packageName))

    override suspend fun getPackageOpForUser(
        userId: Int,
        packageName: String,
        operationName: String,
    ): ShellCommandResult =
        runArgs(AppOpsCommands.getPackageOpForUser(userId, packageName, operationName))

    override suspend fun setPackageOpModeForUser(
        userId: Int,
        packageName: String,
        operationName: String,
        mode: AppOpMode,
    ): ShellCommandResult =
        runArgs(AppOpsCommands.setPackageOpModeForUser(userId, packageName, operationName, mode))

    override suspend fun setUidOpModeForUser(
        userId: Int,
        packageName: String,
        operationName: String,
        mode: AppOpMode,
    ): ShellCommandResult =
        runArgs(AppOpsCommands.setUidOpModeForUser(userId, packageName, operationName, mode))

    private fun shellQuote(arg: String): String {
        if (arg.isNotEmpty() && arg.all { it.isLetterOrDigit() || it in "._-/:@=+" }) {
            return arg
        }
        return "'" + arg.replace("'", "'\"'\"'") + "'"
    }
}

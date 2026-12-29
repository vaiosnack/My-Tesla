package com.example.teslacam.tesla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaRemoteCommandTest {

    private data class SentCommand(
        val identifier: String,
        val command: TeslaCommand,
        val bodyJson: String
    )

    private open class FakeGateway : TeslaRemoteGateway {
        var state: String? = "online"
        var vin: String = "5YJ3E1EA7KF123456"
        var id: Long = 7L
        var trunkOpen: Boolean? = false
        var frunkOpen: Boolean? = false
        var dataError: TeslaApiException? = null
        var sendCommandError: TeslaApiException? = null

        val wakeCalls = mutableListOf<Long>()
        var wakeReturn: () -> String = { "asleep" }
        var wakeError: TeslaApiException? = null
        val pollStates = ArrayDeque<String>()
        var wakeCalled = false

        val commandOutcomes = ArrayDeque<TeslaCommandOutcome>()
        val commands = mutableListOf<SentCommand>()
        val vehicleDataCalls = mutableListOf<Long>()

        override fun resolveVehicle(): TeslaVehicleSummary? {
            if (wakeCalled && pollStates.isNotEmpty()) {
                state = pollStates.removeFirst()
            }
            val current = state ?: return null
            return TeslaVehicleSummary(id, vin, "MyTesla", current)
        }

        override fun wakeUp(vehicleId: Long): String {
            wakeCalls += vehicleId
            wakeCalled = true
            wakeError?.let { throw it }
            return wakeReturn()
        }

        override fun vehicleData(vehicleId: Long): TeslaVehicleData {
            vehicleDataCalls += vehicleId
            dataError?.let { throw it }
            return TeslaVehicleData(trunkOpen = trunkOpen, frunkOpen = frunkOpen)
        }

        override fun sendCommand(identifier: String, command: TeslaCommand, bodyJson: String): TeslaCommandOutcome {
            sendCommandError?.let { throw it }
            commands += SentCommand(identifier, command, bodyJson)
            return commandOutcomes.removeFirstOrNull() ?: TeslaCommandOutcome(success = true)
        }
    }

    private fun executor(
        gateway: FakeGateway,
        proxyUrl: String = "",
        sleeps: MutableList<Long> = mutableListOf(),
        progress: MutableList<String> = mutableListOf(),
        pollIntervalMs: Long = 2_000L,
        wakeMaxWaitMs: Long = 28_000L
    ) = TeslaRemoteCommandExecutor(
        gateway = gateway,
        proxyUrl = proxyUrl,
        sleep = { sleeps += it },
        onProgress = { progress += it },
        pollIntervalMs = pollIntervalMs,
        wakeMaxWaitMs = wakeMaxWaitMs
    )

    // ------------------------------------------------------------------
    // 깨우기 → 명령 → 408 재시도
    // ------------------------------------------------------------------

    @Test
    fun `online vehicle skips wake up and sends climate command`() {
        val gateway = FakeGateway()
        val progress = mutableListOf<String>()
        val result = executor(gateway, progress = progress).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Success)
        assertTrue(gateway.wakeCalls.isEmpty())
        assertEquals(1, gateway.commands.size)
        assertEquals("auto_conditioning_start", gateway.commands[0].command.apiName)
        assertEquals("{}", gateway.commands[0].bodyJson)
        assertEquals("5YJ3E1EA7KF123456", gateway.commands[0].identifier)
        assertEquals(listOf("명령 실행 중…", "완료"), progress)
    }

    @Test
    fun `asleep vehicle wakes polls until online then executes command`() {
        val gateway = FakeGateway()
        gateway.state = "asleep"
        gateway.pollStates.addAll(listOf("asleep", "waking", "online"))
        val sleeps = mutableListOf<Long>()
        val progress = mutableListOf<String>()

        val result = executor(gateway, sleeps = sleeps, progress = progress).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(listOf(7L), gateway.wakeCalls)
        assertEquals(listOf(2_000L, 2_000L), sleeps)
        assertEquals(1, gateway.commands.size)
        assertEquals(listOf("차량 깨우는 중…", "명령 실행 중…", "완료"), progress)
    }

    @Test
    fun `wake up returning online immediately proceeds without sleeping`() {
        val gateway = FakeGateway()
        gateway.state = "asleep"
        gateway.wakeReturn = { "online" }
        val sleeps = mutableListOf<Long>()

        val result = executor(gateway, sleeps = sleeps).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Success)
        assertTrue(sleeps.isEmpty())
        assertEquals(1, gateway.wakeCalls.size)
    }

    @Test
    fun `wake up 408 is treated as still waking`() {
        val gateway = FakeGateway()
        gateway.state = "asleep"
        gateway.wakeError = TeslaApiException("vehicle unavailable", 408, "asleep")
        gateway.pollStates.add("online")

        val result = executor(gateway).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
    }

    @Test
    fun `wake timeout fails clearly after about 28 seconds and sends no command`() {
        val gateway = FakeGateway()
        gateway.state = "asleep"
        val sleeps = mutableListOf<Long>()

        val result = executor(gateway, sleeps = sleeps).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(TeslaRemoteCommandExecutor.WAKE_FAILED_MESSAGE, (result as TeslaCommandResult.Error).message)
        assertEquals(14, sleeps.size)
        assertEquals(28_000L, sleeps.sum())
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `command 408 backs off wakes and retries exactly once`() {
        val gateway = FakeGateway()
        gateway.commandOutcomes.addAll(
            listOf(
                TeslaCommandOutcome(success = false, httpCode = 408, asleep = true),
                TeslaCommandOutcome(success = true)
            )
        )
        val sleeps = mutableListOf<Long>()

        val result = executor(gateway, sleeps = sleeps).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(2, gateway.commands.size)
        assertEquals(listOf(2_000L), sleeps)
        assertEquals(1, gateway.wakeCalls.size)
    }

    @Test
    fun `command 408 twice returns still asleep error`() {
        val gateway = FakeGateway()
        gateway.commandOutcomes.addAll(
            listOf(
                TeslaCommandOutcome(success = false, httpCode = 408, asleep = true),
                TeslaCommandOutcome(success = false, httpCode = 408, asleep = true)
            )
        )

        val result = executor(gateway).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(TeslaRemoteCommandExecutor.STILL_ASLEEP_MESSAGE, (result as TeslaCommandResult.Error).message)
        assertEquals(2, gateway.commands.size)
    }

    @Test
    fun `signed command required is passed through`() {
        val gateway = FakeGateway()
        gateway.commandOutcomes.add(TeslaCommandOutcome(success = false, signedCommandRequired = true, httpCode = 403))

        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.CLIMATE_ON)

        assertEquals(TeslaCommandResult.SignedCommandRequired, result)
    }

    @Test
    fun `rejected command surfaces reason`() {
        val gateway = FakeGateway()
        gateway.commandOutcomes.add(TeslaCommandOutcome(success = false, reason = "not_charging"))

        val result = executor(gateway).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals("not_charging", (result as TeslaCommandResult.Error).message)
    }

    @Test
    fun `missing vehicle returns clear error`() {
        val gateway = FakeGateway()
        gateway.state = null

        val result = executor(gateway).execute(TeslaCommand.CLIMATE_ON)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(TeslaRemoteCommandExecutor.VEHICLE_NOT_FOUND_MESSAGE, (result as TeslaCommandResult.Error).message)
    }

    @Test
    fun `401 from gateway is rethrown for token refresh retry`() {
        val gateway = FakeGateway()
        gateway.sendCommandError = TeslaApiException("unauthorized", 401, "unauthorized")
        var thrown = false
        try {
            executor(gateway).execute(TeslaCommand.CLIMATE_ON)
        } catch (e: TeslaApiException) {
            thrown = e.httpCode == 401
        }
        assertTrue(thrown)
    }

    // ------------------------------------------------------------------
    // 프록시 URL 요구
    // ------------------------------------------------------------------

    @Test
    fun `trunk without proxy or pem fails gracefully without network calls`() {
        val gateway = FakeGateway()
        val result = executor(gateway, proxyUrl = "").execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(TeslaRemoteCommandExecutor.SIGNED_COMMAND_REQUIRED_MESSAGE, (result as TeslaCommandResult.Error).message)
        assertEquals("가상 키 개인키(PEM) 또는 프록시 URL 설정이 필요해요", (result as TeslaCommandResult.Error).message)
        assertTrue(gateway.wakeCalls.isEmpty())
        assertTrue(gateway.commands.isEmpty())
        assertTrue(gateway.vehicleDataCalls.isEmpty())
    }

    @Test
    fun `door unlock without proxy or pem fails gracefully`() {
        val gateway = FakeGateway()
        val result = executor(gateway, proxyUrl = "   ").execute(TeslaCommand.DOOR_UNLOCK)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(TeslaRemoteCommandExecutor.SIGNED_COMMAND_REQUIRED_MESSAGE, (result as TeslaCommandResult.Error).message)
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `direct signing without proxy is allowed when pem is available`() {
        val gateway = FakeGateway()
        val result = TeslaRemoteCommandExecutor(
            gateway = gateway,
            proxyUrl = "",
            directSigningAvailable = true
        ).execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
        assertEquals("actuate_trunk", gateway.commands[0].command.apiName)
        assertEquals("{\"which_trunk\":\"rear\"}", gateway.commands[0].bodyJson)
    }

    @Test
    fun `direct signing without proxy still refuses when pem is absent`() {
        val gateway = FakeGateway()
        val result = TeslaRemoteCommandExecutor(
            gateway = gateway,
            proxyUrl = "",
            directSigningAvailable = false
        ).execute(TeslaCommand.DOOR_UNLOCK)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(
            TeslaRemoteCommandExecutor.SIGNED_COMMAND_REQUIRED_MESSAGE,
            (result as TeslaCommandResult.Error).message
        )
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `non https proxy is rejected`() {
        val gateway = FakeGateway()
        val result = executor(gateway, proxyUrl = "http://proxy.example.com").execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Error)
        assertEquals(TeslaRemoteCommandExecutor.PROXY_HTTPS_MESSAGE, (result as TeslaCommandResult.Error).message)
        assertTrue(gateway.commands.isEmpty())
    }

    // ------------------------------------------------------------------
    // 트렁크 · 프렁크 상태 가드
    // ------------------------------------------------------------------

    @Test
    fun `rear trunk open when already open does not send command`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = true
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.AlreadyInState)
        assertEquals("이미 열려 있어요", (result as TeslaCommandResult.AlreadyInState).message)
        assertTrue(gateway.commands.isEmpty())
        assertEquals(listOf(7L), gateway.vehicleDataCalls)
    }

    @Test
    fun `rear trunk close when already closed does not send command`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = false
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.TRUNK_CLOSE)

        assertTrue(result is TeslaCommandResult.AlreadyInState)
        assertEquals("이미 닫혀 있어요", (result as TeslaCommandResult.AlreadyInState).message)
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `rear trunk open when closed sends rear actuate_trunk body`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = false
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
        assertEquals("actuate_trunk", gateway.commands[0].command.apiName)
        assertEquals("{\"which_trunk\":\"rear\"}", gateway.commands[0].bodyJson)
    }

    @Test
    fun `rear trunk close when open sends rear actuate_trunk body`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = true
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.TRUNK_CLOSE)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
        assertEquals("actuate_trunk", gateway.commands[0].command.apiName)
        assertEquals("{\"which_trunk\":\"rear\"}", gateway.commands[0].bodyJson)
    }

    @Test
    fun `frunk open when already open does not send command`() {
        val gateway = FakeGateway()
        gateway.frunkOpen = true
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.FRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.AlreadyInState)
        assertEquals("이미 열려 있어요", (result as TeslaCommandResult.AlreadyInState).message)
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `frunk open when closed sends front actuate_trunk body`() {
        val gateway = FakeGateway()
        gateway.frunkOpen = false
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.FRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
        assertEquals("actuate_trunk", gateway.commands[0].command.apiName)
        assertEquals("{\"which_trunk\":\"front\"}", gateway.commands[0].bodyJson)
    }

    @Test
    fun `unknown trunk state proceeds with command`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = null
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.TRUNK_CLOSE)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
    }

    @Test
    fun `asleep vehicle wakes before trunk state check and command`() {
        val gateway = FakeGateway()
        gateway.state = "asleep"
        gateway.pollStates.addAll(listOf("online"))
        gateway.trunkOpen = false
        val progress = mutableListOf<String>()

        val result = executor(gateway, proxyUrl = "https://proxy.example.com", progress = progress)
            .execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.wakeCalls.size)
        assertEquals(1, gateway.commands.size)
        assertEquals(listOf("차량 깨우는 중…", "명령 실행 중…", "완료"), progress)
    }

    @Test
    fun `door unlock uses door_unlock api without state guard`() {
        val gateway = FakeGateway()
        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.DOOR_UNLOCK)

        assertTrue(result is TeslaCommandResult.Success)
        assertTrue(gateway.vehicleDataCalls.isEmpty())
        assertEquals("door_unlock", gateway.commands[0].command.apiName)
        assertEquals("{}", gateway.commands[0].bodyJson)
    }

    @Test
    fun `vehicle data 408 during guard falls through to command 408 wake retry`() {
        val gateway = FakeGateway()
        gateway.dataError = TeslaApiException("asleep", 408, "asleep")
        gateway.commandOutcomes.addAll(
            listOf(
                TeslaCommandOutcome(success = false, httpCode = 408, asleep = true),
                TeslaCommandOutcome(success = true)
            )
        )

        val result = executor(gateway, proxyUrl = "https://proxy.example.com").execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(2, gateway.commands.size)
        assertEquals(1, gateway.wakeCalls.size)
    }

    @Test
    fun `command fixed bodies match fleet api`() {
        assertEquals("{}", TeslaCommand.CLIMATE_ON.fixedBody)
        assertEquals("{\"which_trunk\":\"rear\"}", TeslaCommand.TRUNK_OPEN.fixedBody)
        assertEquals("{\"which_trunk\":\"rear\"}", TeslaCommand.TRUNK_CLOSE.fixedBody)
        assertEquals("{\"which_trunk\":\"front\"}", TeslaCommand.FRUNK_OPEN.fixedBody)
        assertEquals("{}", TeslaCommand.DOOR_UNLOCK.fixedBody)
        assertTrue(TeslaCommand.TRUNK_OPEN.requiresProxy)
        assertTrue(TeslaCommand.TRUNK_CLOSE.requiresProxy)
        assertTrue(TeslaCommand.FRUNK_OPEN.requiresProxy)
        assertTrue(TeslaCommand.DOOR_UNLOCK.requiresProxy)
        assertFalse(TeslaCommand.CLIMATE_ON.requiresProxy)
        assertFalse(TeslaCommand.SET_TEMPS.requiresProxy)
    }

    // ------------------------------------------------------------------
    // TeslaWakePoller 단독 검증
    // ------------------------------------------------------------------

    @Test
    fun `wake poller reports polls and sleeps`() {
        val sleeps = mutableListOf<Long>()
        val poller = TeslaWakePoller(sleep = { sleeps += it }, intervalMs = 2_000L, maxWaitMs = 6_000L)
        val states = ArrayDeque(listOf("asleep", "asleep", "online"))
        val outcome = poller.wakeAndWait(wake = { "asleep" }, stateOf = { states.removeFirstOrNull() })

        assertTrue(outcome.awake)
        assertEquals("online", outcome.state)
        assertEquals(3, outcome.checks)
        assertEquals(listOf(2_000L, 2_000L), sleeps)
    }

    @Test
    fun `wake poller times out cleanly`() {
        val sleeps = mutableListOf<Long>()
        val poller = TeslaWakePoller(sleep = { sleeps += it }, intervalMs = 2_000L, maxWaitMs = 6_000L)
        val outcome = poller.wakeAndWait(wake = { "asleep" }, stateOf = { "asleep" })

        assertFalse(outcome.awake)
        assertEquals("asleep", outcome.state)
        assertEquals(3, sleeps.size)
        assertEquals(4, outcome.checks)
    }

    @Test
    fun `wake poller ignores 408 from wake and state calls`() {
        val sleeps = mutableListOf<Long>()
        val poller = TeslaWakePoller(sleep = { sleeps += it }, intervalMs = 1_000L, maxWaitMs = 2_000L)
        var calls = 0
        val outcome = poller.wakeAndWait(
            wake = { throw TeslaApiException("unavailable", 408, "asleep") },
            stateOf = {
                calls++
                if (calls == 1) throw TeslaApiException("unavailable", 408, "asleep") else "online"
            }
        )
        assertTrue(outcome.awake)
        assertEquals(1, sleeps.size)
    }
}

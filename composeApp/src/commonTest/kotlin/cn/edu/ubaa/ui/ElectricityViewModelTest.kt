package cn.edu.ubaa.ui

import cn.edu.ubaa.api.storage.MeterNumberStore
import cn.edu.ubaa.ui.screens.electricity.ElectricityBackend
import cn.edu.ubaa.ui.screens.electricity.ElectricityMeter
import cn.edu.ubaa.ui.screens.electricity.ElectricityMeterInfo
import cn.edu.ubaa.ui.screens.electricity.ElectricityPayResult
import cn.edu.ubaa.ui.screens.electricity.ElectricityViewModel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ElectricityViewModelTest {
  @BeforeTest
  fun setUp() {
    MeterNumberStore.clear()
  }

  @AfterTest
  fun tearDown() {
    MeterNumberStore.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun `stale meter query response does not overwrite newer meter`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedElectricityBackend()
    backend.meterInfoScript += 300L to Result.success(meterInfo("A"))
    backend.meterInfoScript += 10L to Result.success(meterInfo("B"))
    val viewModel = ElectricityViewModel(backend)
    advanceUntilIdle()

    viewModel.onMeterNumberChange("A")
    viewModel.queryMeter()
    runCurrent()
    viewModel.onMeterNumberChange("B")
    viewModel.queryMeter()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("B", state.meterNumber)
    assertEquals("B", state.meterInfo?.meterNo)
    assertFalse(state.isLoadingMeter)
    assertNull(state.error)
    // 旧表号 A 的响应后到被丢弃，不能写回 meterInfo，也不能进入历史记录
    assertEquals(listOf("B"), MeterNumberStore.getAll())
  }

  @Test
  fun `changing meter number invalidates in-flight query`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedElectricityBackend()
    backend.meterInfoScript += 300L to Result.success(meterInfo("A"))
    val viewModel = ElectricityViewModel(backend)
    advanceUntilIdle()

    viewModel.onMeterNumberChange("A")
    viewModel.queryMeter()
    runCurrent()
    assertTrue(viewModel.state.value.isLoadingMeter)

    // 用户改了表号但没再查询：旧表号的响应回来也不能填回 meterInfo
    viewModel.onMeterNumberChange("C")
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("C", state.meterNumber)
    assertNull(state.meterInfo)
    assertFalse(state.isLoadingMeter)
    assertTrue(MeterNumberStore.getAll().isEmpty())
  }

  @Test
  fun `duplicate meter tree loads keep latest response`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedElectricityBackend()
    backend.meterTreeScript += 300L to Result.success(listOf(meter("旧校区", "A")) to emptyList())
    backend.meterTreeScript += 10L to Result.success(listOf(meter("新校区", "B")) to emptyList())
    // init 里会触发第一次 loadMeterTree（慢），先让它进入在途状态，再手动加载一次（快）
    val viewModel = ElectricityViewModel(backend)
    runCurrent()
    assertTrue(viewModel.state.value.isLoadingTree)

    viewModel.loadMeterTree()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertFalse(state.isLoadingTree)
    assertTrue(state.meters.any { it.campus == "新校区" })
    assertTrue(state.meters.none { it.campus == "旧校区" })
    assertEquals(listOf("新校区"), state.campuses)
  }

  @Test
  fun `successful query records meter history`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedElectricityBackend()
    backend.meterInfoScript += 0L to Result.success(meterInfo("20250001"))
    val viewModel = ElectricityViewModel(backend)
    advanceUntilIdle()

    viewModel.onMeterNumberChange("20250001")
    viewModel.queryMeter()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("20250001", state.meterInfo?.meterNo)
    assertEquals(listOf("20250001"), state.meterHistory)
    assertNotNull(state.meterInfo)
  }

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun meterInfo(meterNo: String): ElectricityMeterInfo =
      ElectricityMeterInfo(id = 1, meterNo = meterNo, name = "电表$meterNo", ct = 1, price = 0.5)

  private fun meter(campus: String, identityNo: String): ElectricityMeter =
      ElectricityMeter(id = 1, identityNo = identityNo, campus = campus, name = "电表$identityNo")

  /** 脚本化返回（延迟、结果）；延迟用 [delaySwallowingCancellation] 模拟吞取消。 */
  private class ScriptedElectricityBackend : ElectricityBackend {
    val meterInfoScript = mutableListOf<Pair<Long, Result<ElectricityMeterInfo>>>()
    val meterTreeScript =
        mutableListOf<Pair<Long, Result<Pair<List<ElectricityMeter>, List<String>>>>>()

    override suspend fun fetchMeterTree(refresh: Boolean): List<ElectricityMeter> {
      val script =
          meterTreeScript.removeFirstOrNull()
              ?: (0L to Result.success(emptyList<ElectricityMeter>() to emptyList()))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second.getOrThrow().first
    }

    override suspend fun fetchMeterInfo(meterId: String): ElectricityMeterInfo {
      val script =
          meterInfoScript.removeFirstOrNull()
              ?: (0L to Result.failure(IllegalStateException("未配置电表查询响应")))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second.getOrThrow()
    }

    override suspend fun submitPay(meterId: Int, writePower: Int): ElectricityPayResult =
        ElectricityPayResult.Failure("测试中不提交支付")

    override suspend fun cancelPay(id: Int, serial: String) = Unit

    override fun close() = Unit
  }
}

package cn.edu.ubaa.ui.screens.schedule

/** 星期几（1-7，周一到周日）转中文标签；越界值返回「未知」。 */
internal fun courseDayOfWeekLabel(dayOfWeek: Int): String =
    when (dayOfWeek) {
      1 -> "周一"
      2 -> "周二"
      3 -> "周三"
      4 -> "周四"
      5 -> "周五"
      6 -> "周六"
      7 -> "周日"
      else -> "未知"
    }

/** 节次范围：单节显示「第N节」，多节显示「第A-B节」。 */
internal fun courseSectionRangeLabel(beginSection: Int, endSection: Int): String =
    if (beginSection == endSection) {
      "第${beginSection}节"
    } else {
      "第${beginSection}-${endSection}节"
    }

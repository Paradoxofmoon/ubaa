package cn.edu.ubaa.api.local

import cn.edu.ubaa.model.dto.JudgeAssignmentDetailDto
import cn.edu.ubaa.model.dto.JudgeProblemDto
import cn.edu.ubaa.model.dto.JudgeSubmissionStatus
import io.ktor.client.request.get

internal object LocalJudgeHtmlParsers {
  private val linkOptions = setOf(RegexOption.IGNORE_CASE)
  private val tagRegex = Regex("""<[^>]+>""")
  private val rowRegex = Regex("""<tr\b[^>]*>([\s\S]*?)</tr>""", linkOptions)
  private val cellRegex = Regex("""<(?:th|td)\b[^>]*>([\s\S]*?)</(?:th|td)>""", linkOptions)
  private val tableTagRegex = Regex("""</?table\b[^>]*>""", RegexOption.IGNORE_CASE)
  private val unsubmittedMarkers = listOf("还未提交代码", "未提交文件", "未提交答案", "未作答", "未提交")
  private val submittedMarkers =
      listOf(
          "初次提交时间",
          "首次提交时间",
          "最近一次提交时间",
          "最后一次提交时间",
          "最后一次修改时间",
          "已提交",
          "得分",
          "Accepted",
          "Accept",
      )

  fun parseCourses(html: String): List<LocalJudgeCourseRaw> {
    val regex =
        Regex(
            """<a\b[^>]*href\s*=\s*(?:"[^"]*courselist\.jsp\?courseID=(\d+)[^"]*"|'[^']*courselist\.jsp\?courseID=(\d+)[^']*'|[^\s>]*courselist\.jsp\?courseID=(\d+)[^\s>]*)[^>]*>([\s\S]*?)</a>""",
            linkOptions,
        )
    return regex
        .findAll(html)
        .mapNotNull { match ->
          val courseId =
              match.groupValues.drop(1).take(3).firstOrNull { it.isNotBlank() }
                  ?: return@mapNotNull null
          if (courseId == "0") return@mapNotNull null
          val courseName = cleanText(stripTags(match.groupValues[4]))
          courseName.takeIf { it.isNotBlank() }?.let { LocalJudgeCourseRaw(courseId, it) }
        }
        .distinctBy { it.courseId }
        .toList()
  }

  fun parseAssignments(
      html: String,
      course: LocalJudgeCourseRaw,
  ): List<LocalJudgeAssignmentRaw> {
    val regex =
        Regex(
            """<a\b[^>]*href\s*=\s*(?:"([^"]*assignID=(\d+)[^"]*)"|'([^']*assignID=(\d+)[^']*)'|([^\s>]*assignID=(\d+)[^\s>]*))[^>]*>([\s\S]*?)</a>""",
            linkOptions,
        )
    return regex
        .findAll(html)
        .mapNotNull { match ->
          val href =
              listOf(match.groupValues[1], match.groupValues[3], match.groupValues[5]).firstOrNull {
                it.isNotBlank()
              } ?: return@mapNotNull null
          val assignmentId =
              listOf(match.groupValues[2], match.groupValues[4], match.groupValues[6]).firstOrNull {
                it.isNotBlank()
              } ?: return@mapNotNull null
          if (href.contains("problemContent") || href.contains("judgeDetails")) {
            return@mapNotNull null
          }
          val title = cleanText(stripTags(match.groupValues[7]))
          title
              .takeIf { it.isNotBlank() }
              ?.let {
                LocalJudgeAssignmentRaw(
                    assignmentId = assignmentId,
                    courseId = course.courseId,
                    courseName = course.courseName,
                    title = it,
                )
              }
        }
        .distinctBy { it.assignmentId }
        .toList()
  }

  fun parseAssignmentDetail(
      html: String,
      courseId: String,
      courseName: String,
      assignmentId: String,
      title: String,
  ): JudgeAssignmentDetailDto {
    val plainText = htmlToText(html)
    val startAndEnd =
        Regex(
                """作业时间[：:]\s*(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2})?)\s*至\s*(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2})?)"""
            )
            .find(plainText)
    val maxScore = Regex("""作业满分[：:]\s*([\d.]+)""").find(plainText)?.groupValues?.get(1)
    val totalProblems =
        Regex("""共\s*(\d+)\s*道""").find(plainText)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val explicitMyScore = Regex("""总分[：:]\s*([\d.]+)""").find(plainText)?.groupValues?.get(1)
    val parsedProblems = parseProblems(html)
    val earnedScores = parsedProblems.mapNotNull { it.earnedScore }
    val problems = parsedProblems.map { it.problem }
    val fallbackSubmitted = if (problems.isEmpty()) estimateSubmittedCount(plainText) else 0
    val submittedCount =
        if (problems.isNotEmpty()) {
          problems.count { it.status != JudgeSubmissionStatus.UNSUBMITTED }
        } else {
          fallbackSubmitted
        }
    val resolvedTotalProblems =
        if (totalProblems == 0 && problems.isNotEmpty()) problems.size else totalProblems
    val myScore =
        explicitMyScore ?: earnedScores.takeIf { it.isNotEmpty() }?.sum()?.let(::formatScore)
    val status = resolveStatus(resolvedTotalProblems, submittedCount)

    return JudgeAssignmentDetailDto(
        courseId = courseId,
        courseName = courseName,
        assignmentId = assignmentId,
        title = title,
        startTime = startAndEnd?.groupValues?.get(1)?.let(::normalizeDateTime),
        dueTime = startAndEnd?.groupValues?.get(2)?.let(::normalizeDateTime),
        maxScore = maxScore?.toDoubleOrNull()?.let(::formatScore) ?: maxScore,
        myScore = myScore?.toDoubleOrNull()?.let(::formatScore) ?: myScore,
        totalProblems = resolvedTotalProblems,
        submittedCount = submittedCount,
        submissionStatus = status,
        submissionStatusText =
            submissionStatusText(status, submittedCount, resolvedTotalProblems, myScore, maxScore),
        problems = problems,
        contentPlainText = plainText.ifBlank { null },
    )
  }

  private data class ParsedProblem(
      val problem: JudgeProblemDto,
      val earnedScore: Double?,
  )

  private fun parseProblems(html: String): List<ParsedProblem> {
    return extractTopLevelTables(html).flatMap { table ->
      rowRegex.findAll(removeNestedTables(table)).mapNotNull { row ->
        val cells =
            cellRegex
                .findAll(row.groupValues[1])
                .map { cell -> cleanText(stripTags(cell.groupValues[1])) }
                .toList()
        parseProblemFromCells(cells)
      }
    }
  }

  private fun parseProblemFromCells(cells: List<String>): ParsedProblem? {
    if (cells.size >= 4) {
      val maxScore = parseNumber(cells[2]) ?: return null
      val statusText = cells.drop(3).joinToString(" ")
      val status = detectProblemStatus(statusText) ?: return null
      val earnedScore = parseEarnedScore(statusText)
      return ParsedProblem(
          problem =
              JudgeProblemDto(
                  name = cells[1],
                  score =
                      (earnedScore
                              ?: if (status == JudgeSubmissionStatus.SUBMITTED) maxScore else null)
                          ?.let(::formatScore),
                  maxScore = formatScore(maxScore),
                  status = status,
                  statusText = problemStatusText(status),
              ),
          earnedScore = earnedScore,
      )
    }

    if (cells.size == 2) {
      val status = detectProblemStatus(cells[1]) ?: return null
      val earnedScore = parseEarnedScore(cells[1])
      val index = cells[0].trim().trimEnd('.')
      return ParsedProblem(
          problem =
              JudgeProblemDto(
                  name = if (index.isBlank()) "题目" else "第${index}题",
                  score = earnedScore?.let(::formatScore),
                  maxScore = earnedScore?.let(::formatScore),
                  status = status,
                  statusText = problemStatusText(status),
              ),
          earnedScore = earnedScore,
      )
    }

    return null
  }

  private fun extractTopLevelTables(html: String): List<String> {
    val tables = mutableListOf<String>()
    var depth = 0
    var startIndex = -1
    for (match in tableTagRegex.findAll(html)) {
      val isOpening = !match.value.startsWith("</")
      if (isOpening) {
        if (depth == 0) startIndex = match.range.first
        depth++
      } else if (depth > 0) {
        depth--
        if (depth == 0 && startIndex >= 0) {
          tables += html.substring(startIndex, match.range.last + 1)
          startIndex = -1
        }
      }
    }
    return tables
  }

  private fun removeNestedTables(tableHtml: String): String {
    val output = StringBuilder()
    var depth = 0
    var lastIndex = 0
    for (match in tableTagRegex.findAll(tableHtml)) {
      val isOpening = !match.value.startsWith("</")
      if (isOpening) {
        if (depth <= 1) output.append(tableHtml.substring(lastIndex, match.range.first))
        depth++
        if (depth <= 1) output.append(match.value)
      } else {
        if (depth <= 1) output.append(tableHtml.substring(lastIndex, match.range.first))
        if (depth <= 1) output.append(match.value)
        if (depth > 0) depth--
      }
      lastIndex = match.range.last + 1
    }
    if (depth <= 1 && lastIndex < tableHtml.length) output.append(tableHtml.substring(lastIndex))
    return output.toString()
  }

  private fun estimateSubmittedCount(text: String): Int {
    val choiceEnd =
        listOf("填空题", "编程题", "文件上传题").map { text.indexOf(it) }.filter { it >= 0 }.minOrNull()
            ?: text.length
    val choiceCount = Regex("""得分[：:]\s*[\d.]+""").findAll(text.substring(0, choiceEnd)).count()
    val fillStart = text.indexOf("填空题")
    val fillCount =
        if (fillStart >= 0) {
          val nextSection =
              listOf("编程题", "文件上传题")
                  .map { text.indexOf(it, fillStart + 2) }
                  .filter { it >= 0 }
                  .minOrNull() ?: text.length
          Regex("""得分[：:]\s*[\d.]+""").findAll(text.substring(fillStart, nextSection)).count()
        } else {
          0
        }
    val programmingCount =
        text
            .indexOf("编程题")
            .takeIf { it >= 0 }
            ?.let { Regex("""最后一次提交时间""").findAll(text.substring(it)).count() } ?: 0
    val fileCount =
        text
            .indexOf("文件上传题")
            .takeIf { it >= 0 }
            ?.let { Regex("""初次提交时间""").findAll(text.substring(it)).count() } ?: 0
    return choiceCount + fillCount + programmingCount + fileCount
  }

  private fun detectProblemStatus(text: String): JudgeSubmissionStatus? {
    val normalized = cleanText(text)
    if (unsubmittedMarkers.any { normalized.contains(it) }) return JudgeSubmissionStatus.UNSUBMITTED
    if (submittedMarkers.any { normalized.contains(it, ignoreCase = true) }) {
      return JudgeSubmissionStatus.SUBMITTED
    }
    return null
  }

  private fun resolveStatus(totalProblems: Int, submittedCount: Int): JudgeSubmissionStatus =
      when {
        totalProblems <= 0 -> JudgeSubmissionStatus.UNKNOWN
        submittedCount <= 0 -> JudgeSubmissionStatus.UNSUBMITTED
        submittedCount < totalProblems -> JudgeSubmissionStatus.PARTIAL
        else -> JudgeSubmissionStatus.SUBMITTED
      }

  private fun submissionStatusText(
      status: JudgeSubmissionStatus,
      submittedCount: Int,
      totalProblems: Int,
      myScore: String?,
      maxScore: String?,
  ): String =
      when (status) {
        JudgeSubmissionStatus.SUBMITTED ->
            if (!myScore.isNullOrBlank() && !maxScore.isNullOrBlank()) {
              "已完成 $myScore/$maxScore"
            } else {
              "已完成"
            }
        JudgeSubmissionStatus.PARTIAL -> "进行中($submittedCount/$totalProblems)"
        JudgeSubmissionStatus.UNSUBMITTED -> "未提交"
        JudgeSubmissionStatus.UNKNOWN -> "未知状态"
      }

  private fun problemStatusText(status: JudgeSubmissionStatus): String =
      when (status) {
        JudgeSubmissionStatus.SUBMITTED -> "已提交"
        JudgeSubmissionStatus.UNSUBMITTED -> "未提交"
        JudgeSubmissionStatus.PARTIAL -> "部分提交"
        JudgeSubmissionStatus.UNKNOWN -> "未知状态"
      }

  private fun parseNumber(value: String): Double? {
    val text = cleanText(value)
    return if (Regex("""\d+(?:\.\d+)?""").matches(text)) text.toDoubleOrNull() else null
  }

  private fun parseEarnedScore(value: String): Double? =
      Regex("""得分[：:]\s*([\d.]+)""").find(cleanText(value))?.groupValues?.get(1)?.toDoubleOrNull()

  private fun normalizeDateTime(value: String): String =
      if (value.count { it == ':' } == 1) "$value:00" else value

  private fun formatScore(value: Double): String {
    val integer = value.toLong()
    return if (value == integer.toDouble()) integer.toString() else value.toString()
  }

  private fun htmlToText(html: String): String =
      cleanText(stripTags(html.replace(Regex("""<script\b[\s\S]*?</script>""", linkOptions), " ")))

  private fun stripTags(value: String): String = tagRegex.replace(value, " ")

  private fun cleanText(value: String): String =
      decodeEntities(value).replace('\u00a0', ' ').replace(Regex("""\s+"""), " ").trim()

  private fun decodeEntities(value: String): String =
      value
          .replace("&nbsp;", " ")
          .replace("&amp;", "&")
          .replace("&lt;", "<")
          .replace("&gt;", ">")
          .replace("&quot;", "\"")
          .replace("&#39;", "'")
}

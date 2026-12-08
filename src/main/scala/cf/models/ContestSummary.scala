package cf.models

import zio.json.JsonEncoder

/** Сводная статистика контеста: готовые агрегаты по [[ContestState]], отдаваемые эндпоинтом
  * `GET /api/contests/{id}/summary`.
  *
  * Считается чистой функцией в памяти из кэшированного состояния — без обращений к Codeforces. Заменяет для фронта
  * полный дамп посылок: браузер больше не агрегирует данные сам. Правила агрегирования совпадают с
  * [[cf.metrics.MetricsCollector]]:
  *   - автор посылки — первый член команды в нижнем регистре (`normalizedHandle`);
  *   - время решения и штраф считаются только по посылкам участников с ограничением времени
  *     (`CONTESTANT`/`OUT_OF_COMPETITION`/`VIRTUAL`), штраф в минутах: время/60 + 10×число неудач до `OK`;
  *   - языки уже нормализованы [[cf.utils.LanguageNormalizer]] на уровне клиента.
  */
final case class ContestSummary(
    contestId: Int,
    totalSubmissions: Int,
    uniqueAuthors: Int,
    solvedProblems: Int,
    accepted: Int,
    acceptRate: Double,
    byVerdict: Map[String, Int],
    languages: List[LanguageSummary],
    problems: List[ProblemSummary],
    participants: List[ParticipantSummary],
) derives JsonEncoder

/** Агрегаты по одному языку программирования. */
final case class LanguageSummary(
    name: String,
    total: Int,
    solvedCount: Int,
    verdicts: Map[String, Int],
    avgTimeMs: Option[Double],
    avgMemKb: Option[Double],
) derives JsonEncoder

/** Агрегаты по одной задаче. */
final case class ProblemSummary(
    index: String,
    name: String,
    rating: Option[Int],
    attempts: Int,
    solved: Int,
    firstTryPercent: Double,
    avgAttemptsToAc: Option[Double],
    avgSolveTimeSeconds: Option[Double],
    medianSolveTimeSeconds: Option[Double],
    avgPenalty: Option[Double],
) derives JsonEncoder

/** Агрегаты по одному участнику (для топа на фронте). */
final case class ParticipantSummary(handle: String, solved: Int, attempts: Int) derives JsonEncoder

/** Фабрика сводки: агрегация списка посылок состояния. */
object ContestSummary {

  /** Участники с ограничением времени — только по их посылкам считаются время решения и штраф. */
  private val TimedParticipantTypes = Set("CONTESTANT", "OUT_OF_COMPETITION", "VIRTUAL")

  /** Построить сводку из состояния контеста (чистое вычисление в памяти). */
  def from(contestId: Int, state: ContestState): ContestSummary = {
    val submissions = state.sorted
    val total = submissions.size
    val accepted = submissions.count(_.verdict == "OK")

    ContestSummary(
      contestId = contestId,
      totalSubmissions = total,
      uniqueAuthors = submissions.map(primaryAuthor).toSet.size,
      solvedProblems = submissions.filter(_.verdict == "OK").map(s => (primaryAuthor(s), s.problem.index)).toSet.size,
      accepted = accepted,
      acceptRate = if (total > 0) accepted.toDouble / total else 0.0,
      byVerdict = verdictCounts(submissions),
      languages = summarizeLanguages(submissions),
      problems = summarizeProblems(submissions),
      participants = summarizeParticipants(submissions),
    )
  }

  private def summarizeLanguages(submissions: List[CfSubmission]): List[LanguageSummary] =
    submissions
      .groupBy(_.programmingLanguage)
      .toList
      .map { case (name, subs) =>
        LanguageSummary(
          name = name,
          total = subs.size,
          solvedCount = solvedCount(subs),
          verdicts = verdictCounts(subs),
          avgTimeMs = mean(subs.map(_.timeConsumedMillis.toDouble)),
          avgMemKb = mean(subs.map(_.memoryConsumedBytes.toDouble)).map(_ / 1024.0),
        )
      }
      .sortBy(l => -l.total)

  private def summarizeProblems(submissions: List[CfSubmission]): List[ProblemSummary] =
    submissions
      .groupBy(_.problem.index)
      .toList
      .map { case (index, subs) =>
        val byAuthor = subs.groupBy(primaryAuthor).toList
        val solvedAuthors = byAuthor.filter { case (_, authorSubs) => authorSubs.exists(_.verdict == "OK") }
        val firstTryCount = solvedAuthors.count { case (_, authorSubs) =>
          authorSubs.minBy(_.id).verdict == "OK"
        }

        // Время/штраф — только по решившим и только с учётом ограничения времени (как в MetricsCollector)
        val solveSamples = solvedAuthors.flatMap { case (_, authorSubs) =>
          val timed = authorSubs
            .filter(s => TimedParticipantTypes.contains(s.author.participantType))
            .sortBy(_.id)
          val (rejected, accepted) = timed.span(_.verdict != "OK")
          accepted.headOption.map { ok =>
            val solveTime = ok.relativeTimeSeconds.filter(_ >= 0).getOrElse(0L)
            SolveSample(
              solveTimeSeconds = solveTime,
              attemptsToAc = rejected.size + 1,
              penalty = solveTime / 60.0 + 10.0 * rejected.size,
            )
          }
        }

        ProblemSummary(
          index = index,
          name = subs.head.problem.name,
          rating = subs.head.problem.rating,
          attempts = subs.size,
          solved = solvedAuthors.size,
          firstTryPercent = if (solvedAuthors.nonEmpty) firstTryCount.toDouble / solvedAuthors.size else 0.0,
          avgAttemptsToAc = mean(solveSamples.map(_.attemptsToAc.toDouble)),
          avgSolveTimeSeconds = mean(solveSamples.map(_.solveTimeSeconds.toDouble)),
          medianSolveTimeSeconds = median(solveSamples.map(_.solveTimeSeconds.toDouble)),
          avgPenalty = mean(solveSamples.map(_.penalty)),
        )
      }
      .sortBy(_.index)

  private def summarizeParticipants(submissions: List[CfSubmission]): List[ParticipantSummary] =
    submissions
      .groupBy(primaryAuthor)
      .toList
      .map { case (handle, subs) =>
        ParticipantSummary(handle = handle, solved = solvedCount(subs), attempts = subs.size)
      }
      .sortBy(p => (-p.solved, p.attempts, p.handle))

  /** Число решённых задач: уникальные индексы посылок с вердиктом `OK`. */
  private def solvedCount(subs: List[CfSubmission]): Int =
    subs.filter(_.verdict == "OK").map(_.problem.index).toSet.size

  /** Число посылок по каждому вердикту. */
  private def verdictCounts(subs: List[CfSubmission]): Map[String, Int] =
    subs.groupBy(_.verdict).view.mapValues(_.size).toMap

  /** Основной автор посылки: первый член команды в нижнем регистре (как `normalizedHandle` в MetricsCollector). */
  private def primaryAuthor(s: CfSubmission): String =
    s.author.members.headOption.map(_.handle.toLowerCase).getOrElse("unknown")

  private def mean(values: List[Double]): Option[Double] =
    if (values.nonEmpty) Some(values.sum / values.size) else None

  private def median(values: List[Double]): Option[Double] =
    if (values.isEmpty) None
    else {
      val sorted = values.sorted
      val mid = sorted.size / 2
      Some(if (sorted.size % 2 == 1) sorted(mid) else (sorted(mid - 1) + sorted(mid)) / 2)
    }

  final private case class SolveSample(
      solveTimeSeconds: Long,
      attemptsToAc: Int,
      penalty: Double,
  )
}

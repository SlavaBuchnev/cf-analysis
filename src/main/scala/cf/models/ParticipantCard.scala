package cf.models

import zio.json.JsonEncoder

/** Карточка участника контеста: персональная аналитика по хендлу, отдаваемая эндпоинтом
  * `GET /api/contests/{id}/users/{handle}`.
  *
  * Считается чистой функцией в памяти из кэшированного [[ContestState]] — без обращений к Codeforces; заменяет
  * per-handle аналитику метрик `cf_user_*` (метрики — для агрегатов, разбор участника — по запросу). Посылка
  * учитывается, если хендл входит в `author.members` (сравнение регистронезависимое — командные посылки попадают в
  * карточку каждого члена команды). Правила подсчёта времени и штрафа — как в [[ContestSummary]]: только по посылкам с
  * ограничением времени ([[CfParty.TimedParticipantTypes]]).
  */
final case class ParticipantCard(
    contestId: Int,
    handle: String,
    totalSubmissions: Int,
    solved: Int,
    totalPenalty: Option[Double],
    favoriteLanguage: String,
    languages: Map[String, Int],
    problems: List[ParticipantProblem],
    timeline: List[CfSubmission],
) derives JsonEncoder

/** Персональные агрегаты участника по одной задаче: попытки, факт и «чистота» решения, время и штраф (`None` — если
  * решения с ограничением времени не было).
  */
final case class ParticipantProblem(
    index: String,
    name: String,
    attempts: Int,
    solved: Boolean,
    firstTry: Boolean,
    solveTimeSeconds: Option[Long],
    penalty: Option[Double],
) derives JsonEncoder

/** Фабрика карточки участника: фильтрация и агрегация посылок состояния. */
object ParticipantCard {

  /** Построить карточку участника по хендлу (регистронезависимо); `None` — если у хендла нет посылок в контесте. */
  def from(contestId: Int, handle: String, state: ContestState): Option[ParticipantCard] = {
    val target = handle.toLowerCase
    val subs = state.sorted.filter(_.author.members.exists(_.handle.toLowerCase == target))
    Option.when(subs.nonEmpty) {
      val problems = summarizeProblems(subs)
      val penalties = problems.flatMap(_.penalty)
      ParticipantCard(
        contestId = contestId,
        handle = canonicalHandle(subs, target),
        totalSubmissions = subs.size,
        solved = problems.count(_.solved),
        totalPenalty = Option.when(penalties.nonEmpty)(penalties.sum),
        favoriteLanguage = favoriteLanguage(subs),
        languages = subs.groupBy(_.programmingLanguage).view.mapValues(_.size).toMap,
        problems = problems,
        timeline = subs,
      )
    }
  }

  /** Агрегаты по задачам: попытки, решение, «с первой попытки», время/штраф первого OK (только timed-посылки). */
  private def summarizeProblems(subs: List[CfSubmission]): List[ParticipantProblem] =
    subs
      .groupBy(_.problem.index)
      .toList
      .map { case (index, problemSubs) =>
        val timed = problemSubs.filter(s => CfParty.TimedParticipantTypes.contains(s.author.participantType))
        val (rejected, accepted) = timed.span(_.verdict != "OK")
        val solveTime = accepted.headOption.map(ok => ok.relativeTimeSeconds.filter(_ >= 0).getOrElse(0L))
        ParticipantProblem(
          index = index,
          name = problemSubs.head.problem.name,
          attempts = problemSubs.size,
          solved = problemSubs.exists(_.verdict == "OK"),
          firstTry = problemSubs.head.verdict == "OK",
          solveTimeSeconds = solveTime,
          penalty = solveTime.map(t => t / 60.0 + 10.0 * rejected.size),
        )
      }
      .sortBy(_.index)

  /** Каноническое написание хендла — как в данных Codeforces (а не как ввёл пользователь в URL). */
  private def canonicalHandle(subs: List[CfSubmission], target: String): String =
    subs
      .flatMap(_.author.members)
      .find(_.handle.toLowerCase == target)
      .map(_.handle)
      .getOrElse(target)

  /** Самый частый язык участника; при равенстве счётчиков — лексикографически первый (детерминизм). */
  private def favoriteLanguage(subs: List[CfSubmission]): String =
    subs
      .groupBy(_.programmingLanguage)
      .toList
      .sortBy { case (name, langs) => (-langs.size, name) }
      .head
      ._1
}

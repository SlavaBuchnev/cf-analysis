package cf.models

import zio.Scope
import zio.test.{Spec, TestEnvironment, ZIOSpecDefault, assertTrue}

import cf.models.Fixtures.{mkMember, mkParty, mkProblem, submission}

/** Тесты чистой агрегации [[ParticipantCard]] из [[ContestState]]. */
object ParticipantCardSpec extends ZIOSpecDefault {

  private def sub(
      id: Long,
      handles: List[String],
      index: String,
      verdict: String,
      relTime: Long,
      lang: String,
      participantType: String = "CONTESTANT",
  ): CfSubmission =
    submission(
      id = id,
      contestId = 1,
      relativeTimeSeconds = Some(relTime),
      problem = Some(mkProblem(contestId = 1, index = index)),
      author = Some(mkParty(contestId = Some(1), members = handles.map(mkMember), participantType = participantType)),
      programmingLanguage = lang,
      verdict = verdict,
    )

  /** Сценарий: alice решает A со второй попытки и B с первой; командная посылка (alice+bob) решает C; carol — PRACTICE
    * (без time-статистики); запрос "ALICE" проверяет регистронезависимость и каноническое написание хендла.
    */
  private val scenario = List(
    sub(1, List("alice"), "A", "WRONG_ANSWER", 100, "C++"),
    sub(2, List("alice"), "A", "OK", 300, "C++"),
    sub(3, List("bob"), "A", "OK", 600, "C++"),
    sub(4, List("carol"), "A", "OK", 1000, "C++", participantType = "PRACTICE"),
    sub(5, List("alice"), "B", "OK", 120, "Python"),
    sub(6, List("bob"), "B", "WRONG_ANSWER", 0, "Python"),
    sub(7, List("alice", "bob"), "C", "OK", 500, "C++"),
  )

  private def card(handle: String): Option[ParticipantCard] =
    ParticipantCard.from(1, handle, ContestState.from(scenario))

  def spec: Spec[TestEnvironment & Scope, Any] =
    suite("ParticipantCardSpec")(
      test("обычный участник: сводка, задачи, таймлайн") {
        val c = card("alice").get
        assertTrue(
          c.handle == "alice",
          c.totalSubmissions == 4,
          c.solved == 3,
          c.favoriteLanguage == "C++",
          c.languages == Map("C++" -> 3, "Python" -> 1),
          c.timeline.map(_.id) == List(1L, 2L, 5L, 7L),
          c.totalPenalty.contains(17.0 + 500.0 / 60.0),
        )
      },
      test("по задачам: попытки, firstTry, время и штраф") {
        val problems = card("alice").get.problems
        assertTrue(
          problems.map(_.index) == List("A", "B", "C"),
          problems.find(_.index == "A").exists { p =>
            p.attempts == 2 && p.solved && !p.firstTry &&
            p.solveTimeSeconds.contains(300L) && p.penalty.contains(15.0)
          },
          problems.find(_.index == "B").exists { p =>
            p.attempts == 1 && p.solved && p.firstTry &&
            p.solveTimeSeconds.contains(120L) && p.penalty.contains(2.0)
          },
        )
      },
      test("регистронезависимый поиск, хендл — канонический") {
        val c = card("ALICE").get
        assertTrue(c.handle == "alice", c.totalSubmissions == 4)
      },
      test("командная посылка учитывается у каждого члена команды") {
        val c = card("bob").get
        assertTrue(
          c.totalSubmissions == 3,
          c.solved == 2,
          c.problems.find(_.index == "C").exists(p => p.attempts == 1 && p.solved),
          c.problems.find(_.index == "B").exists(p => !p.solved && p.solveTimeSeconds.isEmpty && p.penalty.isEmpty),
        )
      },
      test("PRACTICE-участник: решение есть, time-статистики нет") {
        val c = card("carol").get
        assertTrue(
          c.solved == 1,
          c.totalPenalty.isEmpty,
          c.problems.headOption.exists(p => p.solved && p.firstTry && p.solveTimeSeconds.isEmpty && p.penalty.isEmpty),
        )
      },
      test("хендл без посылок → None") {
        assertTrue(card("ghost").isEmpty)
      },
    )
}

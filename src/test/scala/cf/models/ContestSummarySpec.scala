package cf.models

import zio.Scope
import zio.test.{Spec, TestEnvironment, ZIOSpecDefault, assertTrue}

/** Тесты чистой агрегации [[ContestSummary]] из [[ContestState]]. */
object ContestSummarySpec extends ZIOSpecDefault {

  private val Alice = "alice"
  private val Bob = "bob"

  private def sub(
      id: Long,
      handle: String,
      index: String,
      verdict: String,
      relTime: Long,
      lang: String,
      timeMs: Int,
      memBytes: Int,
      participantType: String = "CONTESTANT",
  ): CfSubmission =
    Fixtures.submission(
      id = id,
      contestId = 1,
      relativeTimeSeconds = Some(relTime),
      problem = Some(Fixtures.mkProblem(contestId = 1, index = index)),
      author = Some(
        Fixtures.mkParty(
          contestId = Some(1),
          members = List(Fixtures.mkMember(handle)),
          participantType = participantType,
        ),
      ),
      programmingLanguage = lang,
      verdict = verdict,
      timeConsumedMillis = timeMs,
      memoryConsumedBytes = memBytes,
    )

  /** Сценарий: две задачи, три участника; у alice на задаче A — WA, затем OK; carol (PRACTICE) не даёт time-статистики;
    * handle "CAROL" нормализуется в "carol".
    */
  private val scenario = List(
    sub(1, Alice, "A", "WRONG_ANSWER", 100, "C++", 100, 1024),
    sub(2, Alice, "A", "OK", 300, "C++", 200, 2048),
    sub(3, Bob, "A", "OK", 600, "C++", 300, 3072),
    sub(4, "CAROL", "A", "OK", 1000, "C++", 400, 4096, participantType = "PRACTICE"),
    sub(5, Alice, "B", "OK", 120, "Python", 500, 1024),
    sub(6, Bob, "B", "WRONG_ANSWER", 0, "Python", 700, 2048),
  )

  private def summary: ContestSummary = ContestSummary.from(1, ContestState.from(scenario))

  def spec: Spec[TestEnvironment & Scope, Any] =
    suite("ContestSummarySpec")(
      totalsTests,
      languagesTests,
      problemsTests,
      participantsTests,
      edgeCaseTests,
    )

  private def totalsTests = suite("общие агрегаты")(
    test("посылки, авторы, решённые задачи, acceptRate") {
      val s = summary
      assertTrue(
        s.totalSubmissions == 6,
        s.uniqueAuthors == 3,
        s.solvedProblems == 4,
        s.accepted == 4,
        s.acceptRate == 4.0 / 6.0,
        s.byVerdict == Map("OK" -> 4, "WRONG_ANSWER" -> 2),
      )
    },
  )

  private def languagesTests = suite("агрегаты по языкам")(
    test("счётчики, вердикты, средние время/память; сортировка по убыванию total") {
      val s = summary
      assertTrue(
        s.languages.map(_.name) == List("C++", "Python"),
        s.languages.find(_.name == "C++").exists { l =>
          l.total == 4 && l.solvedCount == 1 &&
          l.verdicts == Map("OK" -> 3, "WRONG_ANSWER" -> 1) &&
          l.avgTimeMs.contains(250.0) && l.avgMemKb.contains(2.5)
        },
        s.languages.find(_.name == "Python").exists { l =>
          l.total == 2 && l.solvedCount == 1 &&
          l.verdicts == Map("OK" -> 1, "WRONG_ANSWER" -> 1) &&
          l.avgTimeMs.contains(600.0) && l.avgMemKb.contains(1.5)
        },
      )
    },
  )

  private def problemsTests = suite("агрегаты по задачам")(
    test("попытки, решившие, с первой попытки, время и штраф (PRACTICE исключён из time-статистики)") {
      val s = summary
      assertTrue(
        s.problems.map(_.index) == List("A", "B"),
        s.problems.find(_.index == "A").exists { p =>
          p.attempts == 4 && p.solved == 3 &&
          p.firstTryPercent == 2.0 / 3.0 &&
          p.avgAttemptsToAc.contains(1.5) &&
          p.avgSolveTimeSeconds.contains(450.0) &&
          p.medianSolveTimeSeconds.contains(450.0) &&
          p.avgPenalty.contains(12.5)
        },
      )
    },
    test("задача без time-статистики: None вместо NaN, firstTryPercent по решившим") {
      val s = summary
      assertTrue(
        s.problems.find(_.index == "B").exists { p =>
          p.attempts == 2 && p.solved == 1 &&
          p.firstTryPercent == 1.0 &&
          p.avgAttemptsToAc.contains(1.0) &&
          p.avgSolveTimeSeconds.contains(120.0) &&
          p.medianSolveTimeSeconds.contains(120.0) &&
          p.avgPenalty.contains(2.0) &&
          p.name == "Test problem" && p.rating.contains(1500)
        },
      )
    },
  )

  private def participantsTests = suite("агрегаты по участникам")(
    test("solved/attempts на автора, сортировка solved desc, attempts asc") {
      assertTrue(
        summary.participants.map(p => (p.handle, p.solved, p.attempts)) ==
          List(("alice", 2, 3), ("carol", 1, 1), ("bob", 1, 2)),
      )
    },
  )

  private def edgeCaseTests = suite("краевые случаи")(
    test("пустое состояние — нули и пустые коллекции, без NaN") {
      val s = ContestSummary.from(1, ContestState.empty)
      assertTrue(
        s.totalSubmissions == 0,
        s.uniqueAuthors == 0,
        s.solvedProblems == 0,
        s.accepted == 0,
        s.acceptRate == 0.0,
        s.byVerdict.isEmpty,
        s.languages.isEmpty,
        s.problems.isEmpty,
        s.participants.isEmpty,
      )
    },
    test("посылка без членов команды учитывается под автором unknown") {
      val noMembers = Fixtures.submission(
        id = 1,
        author = Some(Fixtures.mkParty(contestId = Some(1), members = Nil)),
      )
      val s = ContestSummary.from(1, ContestState.from(List(noMembers)))
      assertTrue(
        s.uniqueAuthors == 1,
        s.participants.headOption.exists(_.handle == "unknown"),
      )
    },
  )
}

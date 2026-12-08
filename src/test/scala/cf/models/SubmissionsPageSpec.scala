package cf.models

import zio.Scope
import zio.http.QueryParams
import zio.test.{Spec, TestEnvironment, ZIOSpecDefault, assertTrue}

import cf.models.Fixtures.{mkMember, mkParty, mkProblem, submission}

/** Тесты разбора параметров, фильтрации и пагинации [[SubmissionsPage]] из [[ContestState]]. */
object SubmissionsPageSpec extends ZIOSpecDefault {

  private def sub(id: Long, handle: String, index: String, verdict: String, lang: String): CfSubmission =
    submission(
      id = id,
      contestId = 1,
      problem = Some(mkProblem(contestId = 1, index = index)),
      author = Some(mkParty(contestId = Some(1), members = List(mkMember(handle)))),
      programmingLanguage = lang,
      verdict = verdict,
    )

  private val scenario = List(
    sub(1, "alice", "A", "WRONG_ANSWER", "C++"),
    sub(2, "alice", "A", "OK", "C++"),
    sub(3, "bob", "B", "OK", "Python"),
    sub(4, "alice", "B", "OK", "Python"),
    sub(5, "bob", "A", "TIME_LIMIT_EXCEEDED", "C++"),
  )

  private val state = ContestState.from(scenario)

  private def page(params: (String, String)*): SubmissionsPage =
    SubmissionsPage.from(
      state,
      if (params.isEmpty) QueryParams.empty
      else QueryParams(params.head, params.tail*),
    )

  private def ids(p: SubmissionsPage): List[Long] = p.items.map(_.id)

  def spec: Spec[TestEnvironment & Scope, Any] =
    suite("SubmissionsPageSpec")(
      test("без параметров: все посылки по возрастанию id") {
        val p = page()
        assertTrue(p.total == 5, ids(p) == List(1L, 2L, 3L, 4L, 5L))
      },
      test("пагинация: середина, хвост, границы за концом") {
        assertTrue(
          ids(page("from" -> "1", "count" -> "2")) == List(2L, 3L),
          ids(page("from" -> "4", "count" -> "2")) == List(5L),
          page("from" -> "5", "count" -> "2") == SubmissionsPage(total = 5, items = Nil),
          page("from" -> "100", "count" -> "2") == SubmissionsPage(total = 5, items = Nil),
        )
      },
      test("сортировка desc: порядок и страница") {
        assertTrue(
          ids(page("sort" -> "desc")) == List(5L, 4L, 3L, 2L, 1L),
          ids(page("from" -> "1", "count" -> "2", "sort" -> "desc")) == List(4L, 3L),
        )
      },
      test("фильтры регистронезависимы: handle, verdict, language, problem") {
        assertTrue(
          ids(page("handle" -> "ALICE")) == List(1L, 2L, 4L),
          ids(page("verdict" -> "ok")) == List(2L, 3L, 4L),
          ids(page("language" -> "python")) == List(3L, 4L),
          ids(page("problem" -> "b")) == List(3L, 4L),
        )
      },
      test("комбинация фильтров") {
        val p = page("handle" -> "alice", "verdict" -> "OK", "language" -> "Python")
        assertTrue(p.total == 1, ids(p) == List(4L))
      },
      test("невалидные from/count/sort нормализуются к дефолтам") {
        val p = page("from" -> "-5", "count" -> "abc", "sort" -> "sideways")
        assertTrue(p.total == 5, ids(p) == List(1L, 2L, 3L, 4L, 5L))
      },
      test("фильтр без совпадений: total 0 и пустая страница") {
        val p = page("handle" -> "ghost")
        assertTrue(p.total == 0, p.items.isEmpty)
      },
      test("командная посылка находится по любому члену команды") {
        val team = submission(
          id = 9L,
          author = Some(mkParty(contestId = Some(1), members = List(mkMember("alice"), mkMember("bob")))),
        )
        val p = SubmissionsPage.from(ContestState.from(List(team)), QueryParams("handle" -> "bob"))
        assertTrue(p.total == 1, ids(p) == List(9L))
      },
    )
}

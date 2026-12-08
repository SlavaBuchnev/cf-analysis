package cf.codeforces

import sttp.model.StatusCode
import zio.json.*
import zio.test.{Spec, TestEnvironment, ZIOSpecDefault, assertTrue}

import cf.errors.{ApiFailedError, CfHttpError, ContestNotFoundError}

/** Тесты классификации FAILED-ответов API ([[CodeforcesClient.apiError]]). */
object CodeforcesClientSpec extends ZIOSpecDefault {

  /** Реальный комментарий Codeforces: контест не найден ИЛИ ключ не принадлежит его менеджеру (API отвечает одинаково,
    * валидируя оба параметра и склеивая ошибки через `;`).
    */
  private val notFoundComment =
    """contestId: Contest with id 552273 not found;asManager: Only contest managers can use "asManager" option"""

  def spec: Spec[TestEnvironment, Any] =
    suite("CodeforcesClientSpec")(
      test("«контест не найден» / нет прав менеджера → ContestNotFoundError") {
        assertTrue(
          CodeforcesClient.apiError(552273, Some(notFoundComment)) == ContestNotFoundError(552273),
          CodeforcesClient.apiError(1, Some("contestId: Contest with id 1 does not exist")) == ContestNotFoundError(1),
        )
      },
      test("прочие ошибки API → ApiFailedError") {
        val err = CodeforcesClient.apiError(1, Some("requests: limit of 10000 requests exceeded"))
        assertTrue(err == ApiFailedError("requests: limit of 10000 requests exceeded"))
      },
      test("пустой комментарий → ApiFailedError") {
        val err = CodeforcesClient.apiError(1, None)
        assertTrue(err == ApiFailedError("unknown"))
      },
      test("HTTP 400 с FAILED-телом «контест не найден» (реальный ответ CF) → ContestNotFoundError") {
        val body = s"""{"status":"FAILED","comment":${notFoundComment.toJson}}"""
        assertTrue(
          CodeforcesClient
            .httpError("contest.status", Map("contestId" -> "552273"), StatusCode.BadRequest, body) ==
            ContestNotFoundError(552273),
        )
      },
      test("HTTP-ошибка без FAILED-тела → CfHttpError") {
        val err = CodeforcesClient.httpError("contest.status", Map("contestId" -> "1"), StatusCode.BadRequest, "")
        assertTrue(err == CfHttpError("contest.status", StatusCode.BadRequest.code, ""))
      },
    )
}

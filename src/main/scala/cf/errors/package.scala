/** Доменные ошибки приложения.
  *
  * Типизированные исключения, которыми обмениваются слои. Все наследуют [[cf.errors.AppError]]; порождаются в
  * `cf.codeforces`, в HTTP превращаются в `cf.routes` (тело ошибки `{"error": ...}` — приватный `ErrorResponse` в
  * `ContestsRoutes`).
  */
package cf

package object errors {

  /** Корень иерархии доменных ошибок приложения. Sealed: все виды доменных ошибок перечислены в этом файле. `cause` —
    * опциональная исходная причина (`orNull` — неизбежная граница Java-интеропа `Throwable`).
    */
  sealed abstract class AppError(message: String, cause: Option[Throwable] = None)
      extends RuntimeException(message, cause.orNull)

  /** Транзиентный сбой запроса к Codeforces: сетевая ошибка, таймаут, HTTP 5xx или HTML-заглушка Cloudflare.
    *
    * Такие ошибки участвуют в retry и считаются неудачей для circuit breaker'а. Ошибки API («контест не найден»), parse
    * error и HTTP 4xx транзиентными не считаются — повторы не применяются.
    */
  final case class TransientCfError(message: String, cause: Option[Throwable] = None) extends AppError(message, cause)

  /** Контест не существует (или владелец apiKey не является его менеджером — API отвечает одинаково): типизированная
    * ошибка по FAILED-ответу с маркером «контест не существует». Не транзиентна — не ретраится и не размыкает circuit
    * breaker; роут мапит её в `404`.
    */
  final case class ContestNotFoundError(contestId: Int)
      extends AppError(s"Contest $contestId does not exist or is not available to the key owner")

  /** FAILED-ответ API с произвольным комментарием (лимит запросов, неверные параметры и т.п. — всё, что не распознано
    * как [[ContestNotFoundError]]). Не транзиентна — не ретраится и не размыкает circuit breaker; роут мапит в `500`.
    */
  final case class ApiFailedError(comment: String) extends AppError(s"API error: $comment")

  /** HTTP-ошибка Codeforces (4xx), тело которой не распознано как FAILED-ответ API (не-JSON или без `comment`). Не
    * транзиентна — не ретраится и не размыкает circuit breaker.
    */
  final case class CfHttpError(method: String, statusCode: Int, bodyPreview: String)
      extends AppError(s"$method returned HTTP $statusCode: $bodyPreview")

  /** Тело ответа Codeforces не парсится в [[cf.models.CfApiResponse]] (невалидный JSON). Не транзиентна. */
  final case class CfParseError(detail: String) extends AppError(s"Parse error: $detail")

  /** Аномалия пагинации `contest.status`: очередная страница не продвигает offset. Защитная ветка цикла загрузки. Не
    * транзиентна.
    */
  final case class CfPaginationError(from: Int, batchSize: Int)
      extends AppError(s"Pagination is not advancing (from=$from, batchSize=$batchSize)")

  /** Circuit breaker открыт: запрос к Codeforces отклонён без обращения к API. Не транзиентна для retry — повторы
    * открытую цепь не пробивают.
    */
  final case class CircuitBreakerOpenError() extends AppError("Circuit breaker is open: Codeforces API is unavailable")
}

package cf.routes

import zio.http.*
import zio.json.*
import zio.{Cause, ZIO}

import cf.codeforces.CodeforcesCache
import cf.errors.ContestNotFoundError
import cf.models.{ContestState, ContestSummary, ParticipantCard, SubmissionsPage}

/** Роуты для работы с данными контестов Codeforces.
  *
  * Эндпоинты читают [[cf.models.ContestState]] из кэша: `GET /api/contests/{id}` — полный отсортированный дамп посылок
  * (тяжёлый, оставлен для совместимости до полного перехода фронта на сводку; удаление — отдельным шагом),
  * `GET /api/contests/{id}/summary` — готовая агрегированная сводка ([[cf.models.ContestSummary]] считается в памяти на
  * лету, без обращений к Codeforces), `GET /api/contests/{id}/users/{handle}` — карточка участника
  * ([[cf.models.ParticipantCard]], хендл сравнивается регистронезависимо), `GET /api/contests/{id}/submissions` —
  * страница посылок с фильтрами и пагинацией (разбор и нормализация параметров — в [[cf.models.SubmissionsPage]]).
  * Ошибки — в едином формате `{"error": ...}`: контест не найден → `404`, участник без посылок → `404`, сбой кэша →
  * `500` с записью причины в лог (`ZIO.logErrorCause`). CORS-middleware применяется на уровне `HttpRoutes`.
  */
object ContestsRoutes {
  private case class ErrorResponse(error: String) derives JsonEncoder

  val routes: Routes[CodeforcesCache, Response] =
    Routes(
      Method.GET / "api" / "contests" / int("id") ->
        handler { (id: Int, _: Request) =>
          contestState(id).foldZIO(
            errorResponse(id),
            state => ZIO.succeed(Response.json(state.sorted.toJson)),
          )
        },
      Method.GET / "api" / "contests" / int("id") / "summary" ->
        handler { (id: Int, _: Request) =>
          contestState(id).foldZIO(
            errorResponse(id),
            state => ZIO.succeed(Response.json(ContestSummary.from(id, state).toJson)),
          )
        },
      Method.GET / "api" / "contests" / int("id") / "submissions" ->
        handler { (id: Int, request: Request) =>
          contestState(id).foldZIO(
            errorResponse(id),
            state => ZIO.succeed(Response.json(SubmissionsPage.from(state, request.url.queryParams).toJson)),
          )
        },
      Method.GET / "api" / "contests" / int("id") / "users" / string("handle") ->
        handler { (id: Int, handle: String, _: Request) =>
          contestState(id).foldZIO(
            errorResponse(id),
            state =>
              ParticipantCard.from(id, handle, state) match {
                case Some(card) => ZIO.succeed(Response.json(card.toJson))
                case None => ZIO.succeed(jsonError(Status.NotFound, s"Participant $handle not found in contest $id"))
              },
          )
        },
    )

  private def contestState(id: Int): ZIO[CodeforcesCache, Throwable, ContestState] =
    ZIO.serviceWithZIO[CodeforcesCache](_.get(id))

  /** Единый маппинг ошибок кэша в HTTP-ответ: «контест не найден» → `404`, прочие сбои → `500` с логом причины. */
  private def errorResponse(id: Int)(error: Throwable): ZIO[Any, Nothing, Response] =
    error match {
      case _: ContestNotFoundError =>
        ZIO.succeed(jsonError(Status.NotFound, s"Contest $id not found"))
      case other =>
        ZIO.logErrorCause(s"Failed to load contest $id", Cause.fail(other)) *>
          ZIO.succeed(jsonError(Status.InternalServerError, s"Failed to load contest $id"))
    }

  private def jsonError(status: Status, message: String): Response =
    Response.json(ErrorResponse(message).toJson).copy(status = status)
}

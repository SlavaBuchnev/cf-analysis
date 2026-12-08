package cf.models

import zio.json.{JsonDecoder, JsonEncoder}

/** Ответ API Codeforces: обёртка над списком посылок.
  *
  * @param status
  *   статус ответа (например, `"OK"` или `"FAILED"`)
  * @param result
  *   список посылок
  * @param comment
  *   опциональное сообщение (заполняется при ошибке)
  */
case class CfApiResponse(
    status: String,
    result: List[CfSubmission] = Nil,
    comment: Option[String],
) derives JsonDecoder

/** Задача контеста Codeforces. */
case class CfProblem(
    contestId: Int,
    index: String,
    name: String,
    `type`: String,
    points: Option[Double],
    rating: Option[Int],
    tags: List[String],
) derives JsonDecoder,
      JsonEncoder

/** Автор(ы) посылки: одиночный участник или команда с типом участия (`CONTESTANT`, `OUT_OF_COMPETITION`, `VIRTUAL`,
  * ...).
  */
case class CfParty(
    contestId: Option[Int],
    members: List[CfMember],
    participantType: String,
    teamId: Option[Int],
    teamName: Option[String],
    ghost: Boolean,
    startTimeSeconds: Option[Long],
) derives JsonDecoder,
      JsonEncoder

/** Фабрика [[CfParty]]: классификация типов участия. */
object CfParty {

  /** Типы участия с ограничением времени: только по посылкам таких участников считаются время решения и штраф. */
  val TimedParticipantTypes: Set[String] = Set("CONTESTANT", "OUT_OF_COMPETITION", "VIRTUAL")
}

/** Участник Codeforces (один хендл из состава авторов посылки). */
case class CfMember(handle: String) derives JsonDecoder, JsonEncoder

/** Одна посылка участника в контесте Codeforces. */
case class CfSubmission(
    id: Long,
    contestId: Int,
    creationTimeSeconds: Long,
    relativeTimeSeconds: Option[Long],
    problem: CfProblem,
    author: CfParty,
    programmingLanguage: String,
    verdict: String,
    testset: String,
    passedTestCount: Int,
    timeConsumedMillis: Int,
    memoryConsumedBytes: Int,
) derives JsonDecoder,
      JsonEncoder

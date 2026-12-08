package cf.models

import zio.http.QueryParams
import zio.json.JsonEncoder

/** Страница посылок контеста: ответ эндпоинта `GET /api/contests/{id}/submissions`.
  *
  * @param total
  *   число посылок, прошедших фильтры (до среза страницы) — для пейджера на фронте
  * @param items
  *   срез страницы (`from` + `count`) в порядке сортировки запроса
  */
final case class SubmissionsPage(total: Int, items: List[CfSubmission]) derives JsonEncoder

/** Фабрика страницы посылок: разбор query-параметров, фильтрация и срез состояния (чистое вычисление в памяти).
  *
  * Принимает [[zio.http.QueryParams]] напрямую — единственный потребитель ручки — HTTP-роут, отдельный типизированный
  * запрос не нужен. Offset-пагинация (а не курсор `afterId`) выбрана осознанно: данные лежат в памяти кэша, срез
  * дешёвый, а фронту для пейджера нужен `total` и переход на произвольную страницу. Невалидные `from`/`count`/`sort`
  * нормализуются к дефолтам (строгая валидация с `400` не нужна — клиент ручки наш фронт), пустые фильтры игнорируются,
  * сравнения регистронезависимы (`handle` — по любому члену команды).
  */
object SubmissionsPage {
  val DefaultCount: Int = 100
  val MaxCount: Int = 1000

  /** Отфильтровать посылки по query-параметрам (`from`, `count`, `sort`, `handle`, `verdict`, `language`, `problem`) и
    * нарезать страницу.
    */
  def from(state: ContestState, params: QueryParams): SubmissionsPage = {
    def param(name: String): Option[String] = params.getAll(name).headOption.filter(_.nonEmpty)
    def intParam(name: String, default: Int, valid: Int => Boolean): Int =
      param(name).flatMap(_.toIntOption).filter(valid).getOrElse(default)

    val from = intParam("from", 0, _ >= 0)
    val count = intParam("count", DefaultCount, n => n >= 1 && n <= MaxCount)
    val sortDesc = param("sort").exists(_.equalsIgnoreCase("desc"))
    val handle = param("handle")
    val verdict = param("verdict")
    val language = param("language")
    val problem = param("problem")

    val filtered = state.sorted.filter { s =>
      handle.forall(h => s.author.members.exists(_.handle.equalsIgnoreCase(h))) &&
      verdict.forall(v => s.verdict.equalsIgnoreCase(v)) &&
      language.forall(l => s.programmingLanguage.equalsIgnoreCase(l)) &&
      problem.forall(p => s.problem.index.equalsIgnoreCase(p))
    }
    val ordered = if (sortDesc) filtered.reverse else filtered
    SubmissionsPage(total = filtered.size, items = ordered.slice(from, from + count))
  }
}

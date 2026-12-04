/*
 * Copyright 2024 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.incometaxvcfsandstub.controllers

import org.apache.pekko.actor.ActorSystem
import org.mongodb.scala.model.Filters.equal
import play.api.libs.json.{JsValue, Json, OWrites}
import play.api.mvc.{Action, AnyContent, MessagesControllerComponents}
import play.api.{Configuration, Logger, Logging}
import uk.gov.hmrc.incometaxvcfsandstub.models.HttpMethod.GET
import uk.gov.hmrc.incometaxvcfsandstub.models.*
import uk.gov.hmrc.incometaxvcfsandstub.repositories.{DataRepository, DefaultValues}
import uk.gov.hmrc.incometaxvcfsandstub.utils.{AddDelays, CalculationUtils}
import uk.gov.hmrc.incometaxvcfsandstub.utils.CalculationUtils.*
import uk.gov.hmrc.play.bootstrap.frontend.controller.FrontendController

import javax.inject.{Inject, Singleton}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class CalculationController @Inject()(cc: MessagesControllerComponents,
                                      dataRepository: DataRepository,
                                      requestHandlerController: RequestHandlerController,
                                      defaultValues: DefaultValues)
                                     (implicit val ec: ExecutionContext,
                                      val actorSystem: ActorSystem,
                                      val configuration: Configuration)
  extends FrontendController(cc) with Logging with AddDelays {

  implicit val calcSuccessResponseWrites: OWrites[CalcSuccessReponse] = Json.writes[CalcSuccessReponse]
  implicit val calcSummaryWrites: OWrites[CalcSummary] = Json.writes[CalcSummary]

  val ninoMatchCharacters: String => String = (nino: String) => s"${nino.charAt(0)}${nino.charAt(7)}"

  def getCalcLegacy(nino: String, calcId: String): Action[AnyContent] =
    Action.async { _ =>
      withDelay(700.milliseconds) {
        val id = s"/income-tax/view/calculations/liability/$nino/$calcId"
        dataRepository
          .find(equal("_id", id), equal("method", GET))
          .flatMap {
            case stubData@Some(dataModel: DataModel) =>
              dataModel.response match {
                case Some(_: JsValue) =>
                  Future(Status(stubData.head.status)(stubData.head.response.get))
                case None =>
                  Logger("application").info(
                    s"[CalculationController][getCalcLegacy] " +
                      s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
                  )
                  Future.successful(Status(NO_CONTENT))
              }
            case None =>
              Logger("application").info(
                s"[CalculationController][getCalcLegacy] " +
                  s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
              )
              val fallbackUrl: String = getFallbackUrlLegacy(calcId = calcId)
              defaultValues.getDefaultRequestHandler(url = fallbackUrl)
          }
          .recoverWith {
            case _ => Future.successful(BadRequest(s"Search operation failed: $id"))
          }
      }
    }

  def generateCalculationListTYS(nino: String, taxYearRange: String): Action[AnyContent] = {
    val stubbedCalcListNinoPrefixes: Seq[String] = configuration
      .getOptional[Seq[String]]("stubbedCalcListNinoPrefixes")
      .getOrElse(Seq.empty)

    if (stubbedCalcListNinoPrefixes.exists(prefix => nino.startsWith(prefix))) {
      // Retrieve stubbed response from ATs
      requestHandlerController.getRequestHandler(s"/income-tax/view/calculations/liability/$taxYearRange/$nino", Some(700.milliseconds))
    } else {
      Action.async { _ =>
        withDelay(700.milliseconds) {
          Logger("application").info(s"Generating calculation list for nino: $nino")
          Future {
            createCalResponseModel(nino, Some(getTaxYearRangeEndYear(taxYearRange)), crystallised = true) match {
              case Right(responseModel) =>
                val jsonReponse = Json.toJson(responseModel).toString()
                Ok(Json.parse(jsonReponse))
              case Left(error) =>
                BadRequest(s"Failed with error: $error")
            }
          }
        }
      }
    }
  }

  def generateHipCalculationListTYS(nino: String, taxYearRange: String): Action[AnyContent] = {

    val stubbedCalcListNinoPrefixes: Seq[String] = configuration
      .getOptional[Seq[String]]("stubbedCalcListNinoPrefixes")
      .getOrElse(Seq.empty)

    if (stubbedCalcListNinoPrefixes.exists(prefix => nino.startsWith(prefix))) {
      // Retrieve stubbed response from ATs
      requestHandlerController.getRequestHandler(s"/itsa/income-tax/v1/$taxYearRange/view/calculations/liability/$nino", Some(400.milliseconds))
    } else {
      Action.async { _ =>
        withDelay(400.milliseconds) {
          Logger("application").info(s"Generating calculation list for nino: $nino")
          Future {
            createCalResponseModel(nino, Some(getTaxYearRangeEndYear(taxYearRange)), crystallised = true) match {
              case Right(responseModel) =>
                val jsonReponse = Json.toJson(responseModel).toString()
                Ok(Json.parse(jsonReponse))
              case Left(error) =>
                BadRequest(s"Failed with error: $error")
            }
          }
        }
      }
    }
  }

  def generateCalculationSummary(nino: String, taxYearRange: String): Action[AnyContent] = {

    val stubbedCalcListNinoPrefixes: Seq[String] = configuration
      .getOptional[Seq[String]]("stubbedCalcListNinoPrefixes")
      .getOrElse(Seq.empty)

    if (stubbedCalcListNinoPrefixes.exists(prefix => nino.startsWith(prefix))) {
      // Retrieve stubbed response from ATs
      requestHandlerController.getRequestHandler(s"/income-tax/$taxYearRange/view/$nino/calculations-summary", Some(700.milliseconds))
    } else {
      Action.async { _ =>
        withDelay(700.milliseconds) {
          Logger("application").info(s"Generating calculation list for nino: $nino")
          Future {
            createCalSummaryModel(nino, getTaxYearRangeEndYear(taxYearRange), crystallised = true) match {
              case Right(responseModel) =>
                val jsonReponse = Json.obj(
                  "calculationsSummary" -> Json.toJson(responseModel)
                ).toString()
                Ok(Json.parse(jsonReponse))
              case Left(error) =>
                BadRequest(s"Failed with error: $error")
            }
          }
        }
      }
    }
  }

  def getCalculationDetailsTYS(nino: String, calculationId: String, taxYearRange: String): Action[AnyContent] =
    Action.async { _ =>
      withDelay(700.milliseconds) {
        Logger("application").info(s"Generating calculation details for nino: $nino calculationId: $calculationId")
        val id = s"/income-tax/view/calculations/liability/$taxYearRange/$nino/${calculationId.toLowerCase()}"
        dataRepository
          .find(equal("_id", id), equal("method", GET))
          .flatMap {
            case stubData@Some(dataModel: DataModel) =>
              dataModel.response match {
                case Some(_: JsValue) =>
                  Future(Status(stubData.head.status)(stubData.head.response.get))
                case None =>
                  Logger("application").info(
                    s"[CalculationController][getCalculationDetailsTYS] " +
                      s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
                  )
                  Future.successful(Status(NO_CONTENT))
              }
            case None =>
              Logger("application").info(
                s"[CalculationController][getCalculationDetailsTYS] " +
                  s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
              )
              val fallbackUrl: String = getFallbackUrlTYS(taxYearRange = taxYearRange)
              defaultValues.getDefaultRequestHandler(url = fallbackUrl)
          }
          .recoverWith {
            case _ => Future.successful(BadRequest(s"Search operation failed: $id"))
          }
      }
    }

  def getGetTaxLiabilitySummaryDataSA302(taxYear:String, taxableEntityId:String, calculationId: String): Action[AnyContent] = {
    Action.async{ _ =>
      withDelay(700.milliseconds) {
        Logger("application").info(s"Generating tac liability summary data for SA302 for nino: $taxableEntityId calculationId: $calculationId")
        val id = s"/income-tax/v1/$taxYear/tax-liability-summary/$taxableEntityId/$calculationId"
        dataRepository
          .find(equal("_id", id), equal("method", GET))
          .flatMap {
            case stubData@Some(dataModel: DataModel) =>
              dataModel.response match {
                case Some(_: JsValue) =>
                  Future(Status(stubData.head.status)(stubData.head.response.get))
                case None =>
                  Logger("application").info(
                    s"[CalculationController][getGetTaxLiabilitySummaryDataSA302] " +
                      s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
                  )
                  Future.successful(Status(NO_CONTENT))
              }
            case None =>
              Logger("application").info(
                s"[CalculationController][getGetTaxLiabilitySummaryDataSA302] " +
                  s"Could not find endpoint in Dynamic Stub matching the URI: $id ."
              )
              Future.successful(BadRequest(s"Search operation failed: $id"))
          }
      }
    }
  }


  def getCalculationDetailsHip(nino: String, calculationId: String, taxYearRange: String): Action[AnyContent] = {
    Action.async { _ =>
      withDelay(700.milliseconds) {
        Logger("application").info(s"Generating calculation details for nino: $nino calculationId: $calculationId")
        val id = s"/itsa/income-tax/v1/$taxYearRange/view/calculations/liability/$nino/$calculationId"
        dataRepository
          .find(equal("_id", id), equal("method", GET))
          .flatMap {
            case stubData@Some(dataModel: DataModel) =>
              dataModel.response match {
                case Some(_: JsValue) =>
                  Future(Status(stubData.head.status)(stubData.head.response.get))
                case None =>
                  Logger("application").info(
                    s"[CalculationController][getCalculationDataHip] " +
                      s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
                  )
                  Future.successful(Status(NO_CONTENT))
              }
            case None =>
              Logger("application").info(
                s"[CalculationController][getCalculationData] " +
                  s"Could not find endpoint in Dynamic Stub matching the URI: $id . Calling fallback default endpoint."
              )
              val fallbackUrl: String = getFallbackUrlCalcDataHip(taxYearRange = taxYearRange)
              defaultValues.getDefaultRequestHandler(url = fallbackUrl)
          }
      }
    }
  }

  private def createOverwriteCalculationListUrl(nino: String, taxYear: TaxYear): String = {
    taxYear match {
      case taxYear if taxYear.endYear >= 2026 =>
        Logger("application").info(s"[CalculationController][createOverwriteCalculationListUrl] Overwriting calculation details TYS - 2083")
        s"/income-tax/${taxYear.rangeShort}/view/$nino/calculations-summary"
      case taxYear if taxYear.endYear >= 2024 =>
        Logger("application").info(s"[CalculationController][createOverwriteCalculationListUrl] Overwriting calculation details TYS - 5624")
        s"/itsa/income-tax/v1/${taxYear.rangeShort}/view/calculations/liability/$nino"
      case _ =>
        Logger("application").info(s"[CalculationController][createOverwriteCalculationListUrl] Overwriting calculation details legacy")
        s"/income-tax/list-of-calculation-results/$nino?taxYear=${taxYear.endYearString}"
    }
  }

  def overwriteCalculationList(nino: String, taxYearRange: String, crystallisationStatus: String): Action[AnyContent] =
    Action.async { _ =>
      Logger("application").info(
        s"Overwriting calculation list data for < nino: $nino > < taxYearRange: $taxYearRange > < crystallisationStatus: $crystallisationStatus >"
      )

      TaxYear.createTaxYearGivenTaxYearRange(taxYearRange) match {
        case Some(taxYear) =>
          val url                      = createOverwriteCalculationListUrl(nino, taxYear)
          val crystallisationStatusObj = CrystallisationStatus(crystallisationStatus, nino, taxYear, url)

          dataRepository
            .replaceOne(
              url = crystallisationStatusObj.url,
              updatedFile = crystallisationStatusObj.makeOverwriteDataModel
            )
            .map { result =>
              if (result.wasAcknowledged) {
                Logger("application").info(
                  s"[CalculationController][overwriteCalculationList] Overwrite success! For < url: $url >"
                )
                Ok("Success")
              } else {
                Logger("application").error(
                  s"[CalculationController][overwriteCalculationList] Write was not acknowledged! For < url: $url >"
                )
                InternalServerError("Write was not acknowledged")
              }
            }
            .recoverWith {
              case ex =>
                Logger("application").error(
                  s"[CalculationController][overwriteCalculationList] Update operation failed. < Exception: $ex >"
                )
                Future.failed(ex)
            }
        case None =>
          Logger("application").error(
            s"[CalculationController][overwriteCalculationList] taxYearRange could not be converted to TaxYear"
          )
          Future.failed(new Exception("taxYearRange could not be converted to TaxYear"))
      }

    }

  // HIP #5191 //
  def generateCalculationList(nino: String, taxYear: Option[Int]): Action[AnyContent] =
    Action.async { _ =>
      withDelay(500.milliseconds) {
        logger.info(s"Generating calculation list for nino: $nino, taxYear: $taxYear")
        ninoMatchCharacters(nino) match {
          case "L2" =>
            Future(
              InternalServerError(
                """{"code": "SERVER_ERROR", "reason": "IF is currently experiencing problems that require live service intervention."}"""
              )
            )
          case matchChars if matchChars.startsWith("L") =>
            Future(
              NotFound(
                """{"code": "NOT_FOUND", "reason": "The remote endpoint has indicated that no data can be found."}"""
              )
            )
          case "A1" =>
            Future(
              Ok(
                Json.parse(
                  getCalculationListSuccessResponse(ninoMatchCharacters(nino).toLowerCase, taxYear, crystallised = true)
                )
              )
            )
          //S0 is an exception as calculation ID only accepts characters from a-f
          case "S0" =>
            Future(Ok(Json.parse(getCalculationListSuccessResponse("c9", taxYear, crystallised = true))))
          case _ =>
            Future(Ok(Json.parse(getCalculationListSuccessResponse(ninoMatchCharacters(nino).toLowerCase, taxYear))))
        }
      }
    }
    
  private def overrideLatestCalculationUrl(nino: String): String = {
    s"/itsa/income-tax/v1/25-26/view/calculations/liability/$nino/9d0940ef-9966-4319-a1d2-0d2d12d35eac"
  }

  private def overridePreviousCalculationUrl(nino: String): String = {
    s"/itsa/income-tax/v1/25-26/view/calculations/liability/$nino/0f0b5d95-c719-45f9-a6ec-55fd3144f3d4"
  }

  def overwriteCalculationData(nino: String): Action[AnyContent] =
    Action.async { implicit request =>
      request.body.asJson match {
        case None => Future.successful(BadRequest("[overwriteCalculationData] No JSON found - Expected JSON data"))
        case Some(json) => json.validate[CalculationsModel].fold(
          invalid = _ => Future.successful(BadRequest("[overwriteCalculationData] Invalid JSON data")),
          valid = userModel => {
            val latestCalculationData = CalculationUtils.createCalculationMetadata(userModel.latestCalculationReason)
            val previousCalculationData = CalculationUtils.createCalculationMetadata(userModel.previousCalculationReason)

            for {
              latestCalculationUpdate <- dataRepository.replaceObjectField(overrideLatestCalculationUrl(nino), CalculationUtils.calculationMetadataDataKey, latestCalculationData)
              previousCalculationUpdate <- dataRepository.replaceObjectField(overridePreviousCalculationUrl(nino), CalculationUtils.calculationMetadataDataKey, previousCalculationData)
            } yield {
              (latestCalculationUpdate.wasAcknowledged(), previousCalculationUpdate.wasAcknowledged()) match {
                case (true, true) =>
                  logger.info("Successfully updated calculation details")
                  Ok("Success")
                case (false, false) =>
                  logger.warn("Failed to update both latest and previous calculation details")
                  InternalServerError("Failed to update both latest and previous calculation details")
                case (false, true) =>
                  logger.warn("Failed to update latest calculation details")
                  InternalServerError("Failed to update latest calculation details")
                case (true, false) =>
                  logger.warn("Failed to update previous calculation details")
                  InternalServerError("Failed to update previous calculation details")
              }
            }
          }
        )
      }
    }
}

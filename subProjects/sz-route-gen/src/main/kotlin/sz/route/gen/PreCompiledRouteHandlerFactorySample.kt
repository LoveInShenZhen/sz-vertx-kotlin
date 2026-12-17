package com.github.kklongming.sz.route.gen

import io.vertx.core.Handler
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import kotlinx.coroutines.async
import sz.scaffold.Application
import sz.scaffold.controller.log
import sz.scaffold.controller.ContentTypes
import sz.scaffold.controller.IRouteHandlerFactory
import sz.scaffold.controller.reply.ReplyBase
import sz.scaffold.tools.json.singleLineJson
import kotlin.collections.set

//
// Created by drago on 2026/11/3 周二.
//
class PreCompiledRouteHandlerFactorySample : IRouteHandlerFactory {

    private val preCompiledRouteHandlers: MutableMap<String, Handler<RoutingContext>> = mutableMapOf()

    init {
        addRouteHandler(HttpMethod.GET, "/hello/api_func_no_params") { routingContext ->
            val response = routingContext.response()
            // 对于api请求, 要求浏览器端不缓存
            response.putHeader("Cache-Control", "no-cache")
            response.putHeader("Content-Type", ContentTypes.Json)

            Application.workerScope.async {
                log.debug("RouteHandler: /hello/api_func_no_params")
                val controller = SampleController(httpContext = routingContext)

                val reply = controller.api_func_no_params()
                response.write(reply.singleLineJson())
            }.invokeOnCompletion { ex ->
                if (ex != null) {
                    val reply = ReplyBase()
                    reply.onError(ex)
                    response.write(reply.singleLineJson())
                }

                if (!response.ended()) {
                    response.end()
                }
            }


        }

        addRouteHandler(HttpMethod.GET, "/hello/api_func_with_params") { routingContext ->

            val response = routingContext.response()
            // 对于api请求, 要求浏览器端不缓存
            response.putHeader("Cache-Control", "no-cache")
            response.putHeader("Content-Type", ContentTypes.Json)

            Application.workerScope.async {
                val controller = SampleController(httpContext = routingContext)

                val param1 = controller.getQueryParamsByName("param1")
                val param2 = controller.getQueryParamsByName("param2").toInt()
                val param3 = controller.getQueryParamsByName("param3").toBooleanStrict()

                val reply = controller.api_func_with_params(param1 = param1, param2 = param2, param3 = param3)
                response.write(reply.singleLineJson())
            }.invokeOnCompletion { ex ->
                if (ex != null) {
                    val reply = ReplyBase()
                    reply.onError(ex)
                    response.write(reply.singleLineJson())
                }

                if (!response.ended()) {
                    response.end()
                }
            }
        }

        addRouteHandler(HttpMethod.GET, "/hello/non_api_func_no_params") { routingContext ->
            val response = routingContext.response()

            Application.workerScope.async {
                val controller = SampleController(httpContext = routingContext)
                controller.non_api_func_no_params()
            }.invokeOnCompletion { ex ->
                if (ex != null) {
                    response.statusCode = 500
                    response.statusMessage = "Internal Server Error"
                    response.write(ex.message)
                }

                if (!response.ended()) {
                    response.end()
                }
            }
        }

        addRouteHandler(HttpMethod.GET, "/hello/non_api_func_with_params") { routingContext ->
            val response = routingContext.response()

            Application.workerScope.async {
                val controller = SampleController(httpContext = routingContext)

                val defaults = emptyMap<String, String>()
                val param1 = controller.getQueryParamsByName("param1", defaults)
                val param2 = controller.getQueryParamsByName("param2", defaults).toInt()
                val param3 = controller.getQueryParamsByName("param3", defaults).toBooleanStrict()

                controller.api_func_with_params(param1 = param1, param2 = param2, param3 = param3)
            }.invokeOnCompletion { ex ->
                if (ex != null) {
                    response.statusCode = 500
                    response.statusMessage = "Internal Server Error"
                    response.write(ex.message)
                }

                if (!response.ended()) {
                    response.end()
                }
            }


        }
    }

    override fun getRouteHandler(
        method: HttpMethod,
        path: String
    ): Handler<RoutingContext>? {
        val key = "${method.name()}:${path}"
        return preCompiledRouteHandlers[key]
    }

    private fun addRouteHandler(method: HttpMethod, path: String, handler: Handler<RoutingContext>) {
        preCompiledRouteHandlers["${method.name()}:${path}"] = handler
    }
}
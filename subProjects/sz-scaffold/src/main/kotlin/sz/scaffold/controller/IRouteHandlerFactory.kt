package sz.scaffold.controller

import io.vertx.core.Handler
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext

//
// Created by drago on 2026/11/2 周一.
//
interface IRouteHandlerFactory {

    fun getRouteHandler(method: HttpMethod, path: String): Handler<RoutingContext>?
}
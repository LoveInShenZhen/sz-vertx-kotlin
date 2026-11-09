package com.github.kklongming.sz.route.gen

import io.vertx.ext.web.RoutingContext
import sz.scaffold.controller.ApiController
import sz.scaffold.controller.reply.ReplyBase

//
// Created by drago on 2026/11/3 周二.
//
class SampleController(httpContext: RoutingContext) : ApiController(httpContext) {

    fun api_func_no_params(): ReplyBase {
        val reply = ReplyBase()

        return reply
    }

    fun api_func_with_params(param1: String, param2: Int, param3: Boolean): ReplyBase {
        val reply = ReplyBase()

        return reply
    }

    fun non_api_func_no_params() {

        this.httpContext.response().write("non_api_func_no_params")
    }

    fun non_api_func_with_params(param1: String, param2: Int, param3: Boolean) {
        this.httpContext.response().write("non_api_func_with_params")
    }
}
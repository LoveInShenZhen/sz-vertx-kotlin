package sz.scaffold.cors

import com.typesafe.config.Config
import io.vertx.core.Handler
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import sz.scaffold.Application
import sz.scaffold.ext.getStringListOrEmpty
import sz.scaffold.log

//
// Created by drago on 2026/11/4 周三.
//
class DynamicCorsHandler : Handler<RoutingContext> {

    val config: Config by lazy {
        Application.config
    }

    val allowedOriginsWhitelist:Set<String> by lazy {
        config.getStringListOrEmpty("app.httpServer.cors.allowOriginWhitelist").toSet()
    }

    val allowAnyOrigin: Boolean by lazy {
        allowedOriginsWhitelist.contains("*")
    }

    val allowMethods:Set<String> by lazy {
        config.getStringListOrEmpty("app.httpServer.cors.allowMethods").toSet()
    }

    val allowMethodsNames: String by lazy {
        allowMethods.joinToString(",")
    }

    val defaultAllowHeaders:Set<String> by lazy {
        config.getStringListOrEmpty("app.httpServer.cors.defaultAllowHeaders").toSet()
    }

    val customAllowHeaders:Set<String> by lazy {
        config.getStringListOrEmpty("app.httpServer.cors.customAllowHeaders").toSet()
    }

    val allowHeaders:Set<String> by lazy {
        defaultAllowHeaders.union(customAllowHeaders)
    }

    val allowHeadersNames: String by lazy {
        allowHeaders.joinToString(",")
    }

    val allowExposeHeaders:Set<String> by lazy {
        config.getStringListOrEmpty("app.httpServer.cors.allowExposeHeaders").toSet()
    }

    val allowExposeHeaderNames: String by lazy {
        allowExposeHeaders.joinToString(",")
    }

    val allowCredentials: Boolean by lazy {
        config.getBoolean("app.httpServer.cors.allowCredentials")
    }

    val maxAgeSeconds:Int by lazy {
        config.getInt("app.httpServer.cors.maxAgeSeconds")
    }

    override fun handle(ctx: RoutingContext) {
        log.debug("DynamicCorsHandler handle: ${ctx.request().path()}")
        /// ## 浏览器规则回顾
        //
        //  CORS 分两种请求：
        //
        //  1. **预检请求：OPTIONS**
        //      浏览器先发 OPTIONS，问服务器能不能跨域。
        //      ✅ 此时需要返回：`Access-Control-Allow-Origin`、`Allow-Methods`、`Allow-Headers`、`Max-Age`
        //  2. **真实请求：GET / POST / PUT / DELETE 等（简单请求 + 预检后的真实请求）**
        //      简单请求**不会走 OPTIONS**，直接发业务请求；
        //      哪怕已经预检过的请求，**真实请求返回时，依然必须带上 `Access-Control-Allow-Origin`**。
        //      如果真实响应没有这个头，浏览器照样拦截响应。

        // 所以, 这里检查的是: 是否需要在response里添加 cors 需要的 headers
        val origin = ctx.request().getHeader("Origin")
        if (origin.isNullOrBlank()) {
            // 没有 Origin, 无需要添加CORS头，直接走后续逻辑
            ctx.next()
            return
        }

        if (this.allowAnyOrigin.not() && origin !in allowedOriginsWhitelist) {
            // 有 Origin, 但是不在白名单内, 不需要添加CORS头，直接走后续逻辑
            ctx.next()
            return
        }

        // 有 origin header
        val rsp = ctx.response()

        if (allowCredentials) {
            rsp.putHeader("Access-Control-Allow-Credentials", "true")
        } else {
            rsp.putHeader("Access-Control-Allow-Credentials", "false")
        }
        /// 1. **Access-Control-Request-Headers（请求头，浏览器 → 服务器）**
        //      浏览器：我打算带这些头，行不行？
        //  2. **Access-Control-Allow-Headers（响应头，服务器 → 浏览器，仅预检）**
        //      服务器：可以，这些头允许。
        //  3. **Access-Control-Expose-Headers（响应头，业务请求）**
        //      服务器：前端 JS 可以读取我返回的这些**响应头**。

        if (allowExposeHeaderNames.isNotEmpty()) {
            rsp.putHeader("Access-Control-Expose-Headers", allowExposeHeaderNames)
        }

        if (allowAnyOrigin) {
            // 允许任何origin, 所以这里原样填写从request中获取的origin
            rsp.putHeader("Access-Control-Allow-Origin", origin)
        } else {
            // 需要根据 allowedOrigins白名单进行检查
            if (origin in allowedOriginsWhitelist) {
                // origin在白名单内, 则直接使用origin
                rsp.putHeader("Access-Control-Allow-Origin", origin)
            } else {
                // origin不在白名单内, 则使用第一个白名单内的origin
                rsp.putHeader("Access-Control-Allow-Origin", allowedOriginsWhitelist.first())
            }
        }

        // OPTIONS 请求, 需要返回预检信息
        if (ctx.request().method() == HttpMethod.OPTIONS) {
            rsp.putHeader("Access-Control-Allow-Headers", allowHeadersNames)
            rsp.putHeader("Access-Control-Allow-Methods", allowMethodsNames)
            rsp.putHeader("Access-Control-Max-Age", maxAgeSeconds.toString())
            rsp.statusCode = 204
            rsp.end()
            return
        }

        // 非OPTIONS请求, 直接走后续逻辑
        ctx.next()
        return
    }
}
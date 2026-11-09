package sz.scaffold.controller

import io.vertx.core.buffer.Buffer
import io.vertx.ext.web.RoutingContext
import java.net.URLDecoder

//
// Created by kk on 17/8/16.
//

object ContentTypes {
    val Text = "text/plain; charset=utf-8"
    val Html = "text/html; charset=utf-8"
    val Json = "application/json; charset=utf-8"
    val JavaScript = "text/javascript; charset=utf-8"
}

open class ApiController(val httpContext: RoutingContext) {

    val body: Buffer? by lazy {
        this.httpContext.body().buffer()
    }

    fun contentType(contentType: String) {
        httpContext.response().putHeader("Content-Type", contentType)
    }

    fun contentCharset(): String {
        val contentType = this.httpContext.parsedHeaders().contentType()
        return if (contentType.rawValue().isNullOrBlank()) {
            "UTF-8"
        } else {
            val charsetParas = contentType.parameters().filter { it.key.equals("charset", ignoreCase = true) }.toList()
            if (charsetParas.isEmpty()) {
                "UTF-8"
            } else {
                charsetParas.first().second
            }
        }
    }

    fun formFields(needDecode: Boolean = false, enc: String = "UTF-8"): Map<String, String> {
        return httpContext.request().formAttributes().map {
            if (needDecode) {
                Pair<String, String>(it.key, URLDecoder.decode(it.value, enc))
            } else {
                Pair<String, String>(it.key, it.value)
            }
        }.toMap()
    }

    fun queryParams(): Map<String, String> {
        return httpContext.queryParams().map {
            Pair<String, String>(it.key, it.value)
        }.toMap()
    }

    fun getQueryParamsByName(name: String, defaults: Map<String, String>? = null): String {
        val param = httpContext.queryParams().get(name)
        if (param.isNullOrBlank()) {
            if (defaults != null) {
                if (defaults.containsKey(name)) {
                    return defaults[name]!!
                }
            }

            throw IllegalArgumentException("缺少参数 $name ")
        }
        return param
    }

    fun redirect(newLocation: String) {
        httpContext.response().statusCode = 307
        httpContext.response().putHeader("Location", newLocation).end()
    }

    //    Nginx 配置:
    //
    //    proxy_http_version 1.1;
    //    proxy_set_header   Host             $http_host;
    //    proxy_set_header   X-Real-IP        $remote_addr;
    //    proxy_set_header   X-Forwarded-For  $proxy_add_x_forwarded_for;

    fun clientIp(): String {
        val realIp = this.httpContext.request().getHeader("X-Real-IP")
        val forwardIp = this.httpContext.request().getHeader("X-Forwarded-For")

        if (realIp.isNullOrBlank().not()) {
            return realIp
        }

        // 参考: https://help.aliyun.com/knowledge_detail/40535.html?spm=5176.13394938.0.0.1ce64c27rAvyll
        // 参考: https://help.aliyun.com/knowledge_detail/63121.html?spm=a2c4g.11186623.4.5.7ea45005khRtom
        if (forwardIp.isNullOrBlank().not()) {
            return forwardIp.split(",").first().trim()
        }

        return this.httpContext.request().remoteAddress().host()
    }
}
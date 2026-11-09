package sz.scaffold.controller

import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import org.slf4j.LoggerFactory
import sz.scaffold.Application
import sz.scaffold.annotations.PostForm
import sz.scaffold.annotations.PostJson
import sz.scaffold.controller.reply.ReplyBase
import sz.scaffold.tools.SzException
import sz.scaffold.tools.json.Json.toStrMap
import java.io.File
import java.math.BigDecimal
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.full.createType
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.isSubtypeOf
import kotlin.reflect.full.memberFunctions

//
// Created by kk on 17/8/16.
//

val log = LoggerFactory.getLogger("ApiRoute")

@Suppress("DuplicatedCode")
data class ApiRoute(
    val method: HttpMethod,
    val path: String,
    val controllerKClass: KClass<*>,
    val controllerFun: KFunction<*>,
    val defaults: Map<String, String>
) {

    fun isJsonApi(): Boolean {
        return controllerFun.returnType.isSubtypeOf(ReplyBase::class.createType())
    }

    fun returnType(): KType {
        return controllerFun.returnType
    }

    fun postBodyClass(): KClass<*>? {
        if (method == HttpMethod.POST) {
            val annPostJson = controllerFun.findAnnotation<PostJson>()
            if (annPostJson != null) return annPostJson.value

            val annPostForm = controllerFun.findAnnotation<PostForm>()
            if (annPostForm != null) return annPostForm.value

            return null

        } else {
            return null
        }
    }


    override fun toString(): String {
        return "${this.method} ${this.path} ${this.controllerKClass.qualifiedName} ${this.controllerFun.name}() ${this.defaults}"
    }

    companion object {

        private val builtinRouteControllers: Set<String> by lazy {
            setOf(
                "sz.scaffold.controller.builtIn.Default.sysInfo",
                "controllers.builtin.szebean.CreateTablesSql",
                "controllers.builtin.szebean.DropTablesSql",
                "controllers.builtin.szebean.CreateIndexSql",
                "controllers.builtin.szebean.evolution",
                "sz.api.controllers.ApiDoc.apiIndex",
                "sz.api.controllers.ApiDoc.apiTest",
                "sz.api.controllers.ApiDoc.apiDocMarkdown",
                "sz.api.controllers.ApiDoc.apiDocHtml",
                "sz.api.controllers.ApiDoc.pageIndex",
                "sz.api.controllers.ApiDoc.pageTest"
            )
        }

        private fun KParameter.ParserVal(data: Map<String, String>): Any? {
            if (this.kind != KParameter.Kind.VALUE) {
                throw SzException("参数种类为: ${this.kind}")
            }
            val value = data[this.name!!]
            if (value == null) {
                if (this.type.isMarkedNullable) {
                    return null
                } else {
                    throw SzException("缺少参数: ${this.name} : ${this.type}")
                }
            }

            // 根据参数类型, 从字符串转换成对应的类型, 并且只支持下列类型
            try {
                return when (type.toString().replace("?", "")) {
                    "kotlin.String" -> value
                    "kotlin.Int" -> value.toInt()
                    "kotlin.Short" -> value.toShort()
                    "kotlin.Byte" -> value.toByte()
                    "kotlin.Long" -> value.toLong()
                    "kotlin.Float" -> value.toFloat()
                    "kotlin.Double" -> value.toDouble()
                    "kotlin.Boolean" -> value.toBoolean()
                    "java.math.BigDecimal" -> BigDecimal(value)
                    else -> throw SzException("控制器方法参数自动转换器无法将字符串: $value 转换成指定数据类型: $type")
                }

            } catch (ex: Exception) {
                if (ex is SzException) throw ex
                throw SzException("参数 ${this.name} 的值不是一个有效的 ${this.type}")
            }
        }

        fun RoutingContext.queryParams(defaults: Map<String, String>): Map<String, String> {
            val result = this.request()
                .params()
                .map { Pair(it.key, it.value) }
                .toMap()
                .toMutableMap()

            val shouldAdd = defaults.filter { !result.containsKey(it.key) }

            result.putAll(shouldAdd)

            return result.toMap()
        }

        fun parseFromFile(routeFile: File): List<ApiRoute> {
            return routeFile.readLines()
                .map { it.trim() }
                .filter {
                    // 排除 注释行 和 空行
                    !it.startsWith("#") && !it.startsWith("//") && it.isNotBlank()
                }.map { parse(it) }
        }

        private fun parse(routeDef: String): ApiRoute {
            val routeRegex = """(GET|POST|HEAD|PUT)\s+(/\S*)\s+(\S+)\s*(\{.*\})?$""".toRegex()
            if (routeRegex.matches(routeDef)) {
                val parts = routeRegex.matchEntire(routeDef)!!.groupValues
                val method = parts[1].trim()
                val path = parts[2].trim()
                val controllerClassPath = parts[3].trim()

                val defaultsPart = parts[4].trim()
                val defaultArgs = if (defaultsPart.isEmpty()) {
                    mapOf()
                } else {
                    toStrMap(defaultsPart)
                }

                val controllerClassName = controllerClassPath.split(".").dropLast(1).joinToString(".")
                val controllerKClazz = loadKClass(controllerClassName)
                val controllerFunName = controllerClassPath.split(".").last()

                val funList = controllerKClazz.memberFunctions.filter { it.name == controllerFunName }
                if (funList.isEmpty()) {
                    throw SzException("在控制器: $controllerClassName 找不到方法: $controllerFunName")
                }
                if (funList.size > 1) {
                    throw SzException("控制器方法不能够重名/重载: $controllerClassPath")
                }

                return ApiRoute(
                    method = HttpMethod.valueOf(method),
                    path = path,
                    controllerKClass = controllerKClazz,
                    controllerFun = funList.first(),
                    defaults = defaultArgs
                )

            } else {
                throw SzException("route definition syntax error: $routeDef")
            }
        }

        private fun loadKClass(className: String): KClass<*> {
            try {
                return Application.classLoader.loadClass(className).kotlin
            } catch (ex: ClassNotFoundException) {
                throw SzException("找不到控制器类: \"$className\"")
            }
        }
    }
}

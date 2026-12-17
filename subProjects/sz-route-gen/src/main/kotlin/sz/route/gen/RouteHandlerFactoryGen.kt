package sz.route.gen

import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import sz.scaffold.controller.ApiRoute
import sz.scaffold.controller.reply.ReplyBase
import sz.scaffold.log
import java.io.File
import kotlin.reflect.KParameter
import kotlin.reflect.full.createType
import kotlin.reflect.full.isSubtypeOf

//
// 用 kotlinpoet 生成 PreCompiledRouteHandlerFactory 的示例
// Created by drago on 2026/11/3 周二.
//

// ---------------------------------------------------------------------------
// 1. 描述要被生成的数据 (实际项目里这些信息来自注解扫描 / 反射)
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// 2. 生成过程中用到的类型常量
// ---------------------------------------------------------------------------

private val HANDLER = ClassName("io.vertx.core", "Handler")
private val ROUTING_CONTEXT = ClassName("io.vertx.ext.web", "RoutingContext")
private val HTTP_METHOD = ClassName("io.vertx.core.http", "HttpMethod")
private val CONTENT_TYPES = ClassName("sz.scaffold.controller", "ContentTypes")
private val ROUTE_HANDLER_FACTORY = ClassName("sz.scaffold.controller", "IRouteHandlerFactory")
private val REPLY_BASE = ClassName("sz.scaffold.controller.reply", "ReplyBase")
private val MUTABLE_MAP = ClassName("kotlin.collections", "MutableMap")

/** 「.singleLineJson()」是扩展函数, 用 MemberName 表示, kotlinpoet 会自动处理 import */
private val SINGLE_LINE_JSON = MemberName("sz.scaffold.tools.json", "singleLineJson")

private val APPLICATION = ClassName("sz.scaffold", "Application")

/** async 是 CoroutineScope 的扩展函数, 同样用 MemberName 让 kotlinpoet 自动生成 import kotlinx.coroutines.async */
private val ASYNC = MemberName("kotlinx.coroutines", "async")

/** log 是 sz.scaffold 包里的顶层属性, 用 MemberName 让 kotlinpoet 自动生成 import sz.scaffold.log */
private val LOG = MemberName("sz.scaffold", "log")

private val ROUTE_HANDLER = HANDLER.parameterizedBy(ROUTING_CONTEXT)
private const val CTX = "routingContext"
private const val RSP = "response"

// ---------------------------------------------------------------------------
// 3. 生成入口
// ---------------------------------------------------------------------------

fun generateRouteHandlerFactoryFile(
    packageName: String,
    className: String,
    routes: List<ApiRoute>,
    destDir: String,
) {
    val fileSpec = generateRouteHandlerFactory(packageName, className, routes)
    fileSpec.writeTo(File(destDir))
}


/**
 * 生成 `class XxxRouteHandlerFactory : IRouteHandlerFactory`
 */
fun generateRouteHandlerFactory(
    packageName: String,
    className: String,
    routes: List<ApiRoute>,
): FileSpec {
    val type = TypeSpec.classBuilder(className)
        .addSuperinterface(ROUTE_HANDLER_FACTORY)
        // private val preCompiledRouteHandlers: MutableMap<String, Handler<RoutingContext>> = mutableMapOf()
        .addProperty(
            PropertySpec.builder(
                "preCompiledRouteHandlers",
                MUTABLE_MAP.parameterizedBy(String::class.asClassName(), ROUTE_HANDLER),
            )
                .addModifiers(KModifier.PRIVATE)
                .initializer("mutableMapOf()")
                .build()
        )
        // init { addRouteHandler(...) { ... } ... }
        .addInitializerBlock(
            CodeBlock.builder()
                .apply {
                    routes.forEachIndexed { index, route ->
                        if (index > 0) add("\n\n") // 两条路由之间空一行
                        add(
                            "addRouteHandler(%T.%L, %S) %L",
                            HTTP_METHOD, route.method.name(), route.path, handlerLambda(route),
                        )
                    }
                    add("\n") // 收尾的换行, 让 init 的 } 单独成行
                }
                .build()
        )
        .addFunction(getRouteHandlerFun())
        .addFunction(addRouteHandlerFun())
        .build()

    return FileSpec.builder(packageName, className)
        .addType(type)
        .build()
}

private fun funcParamsConverter(param: KParameter): String {
    return when (param.type.toString().replace("?", "")) {
        "kotlin.String" -> ""
        "kotlin.Int" -> ".toInt()"
        "kotlin.Short" -> ".toShort()"
        "kotlin.Byte" -> ".toByte()"
        "kotlin.Long" -> ".toLong()"
        "kotlin.Float" -> ".toFloat()"
        "kotlin.Double" -> ".toDouble()"
        "kotlin.Boolean" -> ".toBooleanStrict()"
        else -> throw IllegalArgumentException("controller 方法不支持的参数类型: ${param.type}; 参数 ${param.name}")
    }
}

// ---------------------------------------------------------------------------
// 4. 各个成员: init 里的 lambda、getRouteHandler、addRouteHandler
// ---------------------------------------------------------------------------


fun buildDefaultsCodeBlock(defaultParams: Map<String, String>): CodeBlock {
    val entriesBlock = CodeBlock.builder()
    for ((k, v) in defaultParams) {
        entriesBlock.add("%S to %S,\n", k, v)
    }

    return CodeBlock.builder()
        .add("val defaults = mapOf<%T, %T>(\n", STRING, STRING)
        .indent()
        .add(entriesBlock.build())
        .unindent()
        .add(")")
        .build()
}

/**
 * 生成 `{ routingContext -> ... }` 这个 Handler 的 lambda.
 *
 * kotlinpoet 没有专门的 lambda API, 直接手写 `{` ... `}` + indent/unindent 即可.
 */
private fun handlerLambda(route: ApiRoute): CodeBlock {
    try {
        val isApi = route.controllerFun.returnType.isSubtypeOf(ReplyBase::class.createType())

        return CodeBlock.builder()
            .add("{·%L ->\n", CTX) // 「·」是不可换行空格, 防止 kotlinpoet 在这里折行
            .indent()
            .apply {
                // val response = routingContext.response()
                addStatement("val %N = %N.response()", RSP, CTX)
                add("// 对于api请求, 要求浏览器端不缓存\n")
                addStatement("%N.putHeader(%S, %S)", RSP, "Cache-Control", "no-cache")
                addStatement("%N.putHeader(%S, %T.Json)", RSP, "Content-Type", CONTENT_TYPES)
                add("\n")

                // Application.workerScope.async {
                beginControlFlow("%T.workerScope.%M", APPLICATION, ASYNC)
                addStatement("%M.debug(%S)", LOG, "RouteHandler: ${route.path}")
                addStatement("val controller = %T(httpContext = %N)", route.controllerKClass, CTX)
                add("\n")

                var defaults = "null"
                if (route.defaults.isNotEmpty()) {
                    add(buildDefaultsCodeBlock(route.defaults))
                    add("\n")

                    defaults = "defaults"
                }

                // 过滤出控制器方法的 **普通具名值参数**
                val funcArgs = route.controllerFun.parameters.filter { it.kind == KParameter.Kind.VALUE }

                funcArgs.forEach { param ->
                    addStatement(
                        "val %N = controller.getQueryParamsByName(%S, %L)%L",
                        param.name, param.name, defaults, funcParamsConverter(param)
                    )
                }

                // 「·」不可换行空格, 避免 KotlinPoet 把长调用折行
                val args = funcArgs.joinToString(",·") { "${it.name}·=·${it.name}" }
                if (isApi) {
                    // 返回值是 ReplyBase 子类
                    addStatement("val reply = controller.%L(%L)", route.controllerFun.name, args)
                    addStatement("%N.write(reply.%M())", RSP, SINGLE_LINE_JSON)
                } else {
                    addStatement("controller.%L(%L)", route.controllerFun.name, args)
                }

                // 控制流 API 会自动补 " {", 所以 async lambda 的收尾 + invokeOnCompletion 链接只能手动拼:
                // 关闭 async lambda (先 unindent 回到与 async 同级), 再开 invokeOnCompletion 的 lambda
                unindent()
                add("}.invokeOnCompletion·{·ex·->\n")
                indent()

                beginControlFlow("if (ex != null)")
                if (isApi) {
                    addStatement("val reply = %T()", REPLY_BASE)
                    addStatement("reply.onError(ex)")
                    addStatement("%N.write(reply.%M())", RSP, SINGLE_LINE_JSON)
                } else {
                    addStatement("response.statusCode = 500")
                    addStatement("response.statusMessage = %S", "Internal Server Error")
                    addStatement("%N.write(ex.message)", RSP)
                }
                endControlFlow()
                add("\n")

                beginControlFlow("if (!%N.ended())", RSP)
                addStatement("%N.end()", RSP)
                endControlFlow()

                // 关闭 invokeOnCompletion 的 lambda
                unindent()
                add("}\n")

            }
            .unindent()
            .add("}")
            .build()
    } catch (ex: Exception) {
        log.error("生成 $route 的 handlerLambda 失败", ex)
        throw ex
    }
}

private fun getRouteHandlerFun(): FunSpec =
    FunSpec.builder("getRouteHandler")
        .addModifiers(KModifier.OVERRIDE)
        .addParameter("method", HTTP_METHOD)
        .addParameter("path", String::class)
        .returns(ROUTE_HANDLER.copy(nullable = true)) // Handler<RoutingContext>?; 接口签名本来就允许返回 null
        .addCode(
            CodeBlock.builder()
                .addStatement("val key = %L", MAP_KEY_EXPR)
                .addStatement("return preCompiledRouteHandlers[key]")
                .build()
        )
        .build()

private fun addRouteHandlerFun(): FunSpec =
    FunSpec.builder("addRouteHandler")
        .addModifiers(KModifier.PRIVATE)
        .addParameter("method", HTTP_METHOD)
        .addParameter("path", String::class)
        .addParameter("handler", ROUTE_HANDLER)
        // 注意: 用 %P 生成字符串模板会被 kotlinpoet 写成 """...""" 原始字符串,
        // 这里直接用 %L 输出一段手写的字符串字面量
        .addStatement("preCompiledRouteHandlers[%L] = handler", MAP_KEY_EXPR)
        .build()

/** 生成出来的字面量: "${method.name()}:${path}" */
private const val MAP_KEY_EXPR = $$"\"${method.name()}:${path}\""


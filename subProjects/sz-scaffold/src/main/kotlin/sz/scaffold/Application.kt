package sz.scaffold

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import io.vertx.core.Vertx
import io.vertx.core.VertxOptions
import io.vertx.core.http.HttpServer
import io.vertx.core.http.HttpServerOptions
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.Router
import io.vertx.ext.web.handler.BodyHandler
import io.vertx.ext.web.handler.StaticHandler
import jodd.exception.ExceptionUtil
import jodd.io.FileNameUtil
import jodd.io.FileUtil
import jodd.util.SystemInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.slf4j.LoggerFactory
import sz.scaffold.controller.ApiRoute
import sz.scaffold.controller.BodyHandlerOptions
import sz.scaffold.controller.IRouteHandlerFactory
import sz.scaffold.cors.DynamicCorsHandler
import sz.scaffold.dispatchers.IDispatcherFactory
import sz.scaffold.ext.filePathJoin
import sz.scaffold.tools.SzException
import sz.scaffold.tools.json.toShortJson
import java.io.File
import java.lang.management.ManagementFactory
import java.net.InetAddress
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.io.path.absolutePathString


//
// Created by kk on 17/8/19.
//
@Suppress("MemberVisibilityCanBePrivate", "HasPlatformType")
object Application {

    private val log = LoggerFactory.getLogger("sz.vertx.scaffold")
    private val startHandlers = mutableMapOf<Int, MutableList<() -> Unit>>()
    private val stopHandlers = mutableMapOf<Int, MutableList<() -> Unit>>()

    val config: Config by lazy {
        ConfigFactory.load()
    }
    val app_home_dir: String
    val classLoader = Application::class.java.classLoader

    val hideApiErrorDetails: Boolean by lazy {
        config.getBoolean("app.httpServer.hideApiErrorDetails")
    }
    val hideBizLogicExceptionDetails: Boolean by lazy {
        config.getBoolean("app.httpServer.hideBizLogicExceptionDetails")
    }

    val mainRouter: Router by lazy { Router.router(vertx) }

    private var _vertx: Vertx? = null

    val vertx: Vertx
        get() {
            if (_vertx == null) {
                throw SzException("Application has not initialized vertx.")
            }
            return _vertx!!
        }

    private var _vertxOptions: VertxOptions? = null
    val vertxOptions: VertxOptions
        get() {
            if (_vertxOptions == null) {
                throw SzException("Application has not initialized vertx.")
            }
            return _vertxOptions!!
        }

    init {
        writePidFile()

        // setup use SLF4JLogDelegateFactory
        // ref: https://vertx.io/docs/vertx-core/java/#_configuring_with_the_system_property
        System.setProperty("vertx.logger-delegate-factory-class-name", "io.vertx.core.logging.SLF4JLogDelegateFactory")

        app_home_dir = appHome()

        this.regOnStartHandler(Int.MIN_VALUE) {
            log.info("Application start on http://localhost:${config.getInt("app.httpServer.port")} ...")
        }

        this.regOnStopHandler(Int.MAX_VALUE) {
            log.info("Application stop ...")
            val stopVertxFuture = CompletableFuture<Boolean>()
            vertx.close().onComplete { res ->
                if (res.failed()) {
                    log.error(ExceptionUtil.exceptionChainToString(res.cause()))
                    stopVertxFuture.complete(false)
                } else {
                    stopVertxFuture.complete(true)
                }
            }

            if (stopVertxFuture.get()) {
                log.info("Stop vertx successfully.")
            } else {
                log.error("Stop vertx failed.")
            }
        }
    }

    fun appHome(): String {
        // 先检查是否有设置 APP_HOME 环境变量
        val app_home_from_env = System.getenv("APP_HOME")
        val app_home_from_prop = System.getProperty("SZ_APP_HOME")

        val _app_home = app_home_from_env ?: app_home_from_prop

        if (_app_home.isNullOrBlank()) {
            // 如果没有指定 APP_HOME 环境变量, 则根据 application.conf 的路径来推断;
            // application.conf 的路径由 config.file 这个 system property 来指定
            val config_file_prop = System.getProperty("config.file")
            if (config_file_prop.isNullOrEmpty()) {
                throw SzException("请指定 config.file")
            }

            val app_conf_path = Path.of(config_file_prop)
            // 根据 config.file property得到 application.conf 的路径, 父目录就是 conf 目录, 再上一级就是 app 的目录了
            return app_conf_path.parent.parent.absolutePathString()
        } else {
            return _app_home
        }
    }

    fun setupVertx(appVertx: Vertx? = null) {
        if (_vertx != null) {
            throw SzException("The vertx of Application has been initialized. Do not initialize it again.")
        }
        _vertx = appVertx ?: createVertx()
    }

    fun setupVertxByOptions(appVertxOptions: VertxOptions) {
        _vertxOptions = appVertxOptions
        _vertx = createVertx()
    }

    private fun createVertx(): Vertx {
        if (_vertxOptions == null) {
            // 从配置文件中读取 VertxOptions
            this._vertxOptions = buildVertxOptions()
        }

        log.info("Vertx: only support standalone mode")
        return Vertx.builder().with(this.vertxOptions).build()

    }

    fun setupOnStartAndOnStop() {
        // 执行 OnStart 方法
        startHandlers.toSortedMap().flatMap { it.value }.forEach { it() }

        // 注册 OnStop 方法
        Runtime.getRuntime().addShutdownHook(object : Thread() {
            override fun run() {
                stopHandlers.toSortedMap().flatMap { it.value }.forEach { it() }
            }
        })
    }

    private fun loadRouteFromFiles(files: List<File>): List<ApiRoute> {
        return files.flatMap { file -> ApiRoute.parseFromFile(file) }
    }

    // 检查在 route 文件 和 subRoutes 目录下的 *.route 里定义的route 的 method + path 没有重复的
    private fun checkApiRoutes(apiRoutes: List<ApiRoute>) {
        val routeMap = mutableMapOf<String, Int>()
        apiRoutes.forEach {
            if (it.path.startsWith("/builtinstatic/")) {
                throw SzException("[/builtinstatic/*] is designed to deal with static file resources, please change the routing path definition: ${it.path}")
            }
            val key = "${it.method.name()}  ${it.path}"
            val count = routeMap.getOrDefault(key, 0)
            routeMap[key] = count + 1
        }

        val errRoutes = routeMap.filter { it.value > 1 }.map { it.key }
        if (errRoutes.isNotEmpty()) {
            throw SzException(
                "The following routes are repeatedly defined, please check route file:\n${
                    errRoutes.joinToString(
                        "\n"
                    )
                }"
            )
        }

    }

    /**
     * 获取对应文件, 相对路径是相对于应用的根目录的 (即 bin/ conf/ 这2个子目录的父目录)
     */
    fun getFile(relativePath: String): File {
        return File(filePathJoin(app_home_dir, relativePath))
    }

    // 从 conf/route 文件, 以及 conf/sub_routes/*.route 子路由文件里加载路由配置
    fun loadApiRouteFromRouteFiles(confDir: Path = Path.of(app_home_dir, "conf")): List<ApiRoute> {

        val routeFiles = mutableListOf(confDir.resolve("route").toFile())    // conf/route
        val subRoutesFolder = confDir.resolve("sub_routes").toFile()  // conf/sub_routes
        if (subRoutesFolder.exists() && subRoutesFolder.isDirectory) {
            val files = subRoutesFolder.walk().filter { it.isFile && it.extension == "route" }
            routeFiles.addAll(files)
        }

        val apiRoutes = loadRouteFromFiles(routeFiles)
        checkApiRoutes(apiRoutes)

        return apiRoutes
    }

    fun initMainRouter(): Router {
        val bodyHandlerOptions = this.bodyHandlerOptions()
        mainRouter.route().handler(
            BodyHandler.create()
                .setMergeFormAttributes(bodyHandlerOptions.mergeFormAttributes)
                .setBodyLimit(bodyHandlerOptions.bodyLimit)
                .setDeleteUploadedFilesOnEnd(bodyHandlerOptions.deleteUploadedFilesOnEnd)
                .setUploadsDirectory(bodyHandlerOptions.uploadsDirectory)
        ).handler(DynamicCorsHandler())
        return mainRouter
    }

    /**
     * 挂载内置的处理 /builtinstatic 路径下静态文件的路由
     * api 文档界面需要调用此函数
     */
    private fun mountBuiltinStaticFileRoute() {
        // /builtinstatic/* , 该 path 是约定专门用于处理静态文件的
        mainRouter.route("/builtinstatic/*").handler(StaticHandler.create())
    }

    fun mountApiRoutes(routeHandlerFactory: IRouteHandlerFactory) {
        val apiRoutes = loadApiRouteFromRouteFiles()
        val hasApiDocApiRoute = apiRoutes.find { it.path.startsWith("/api/builtin/") } != null
        if (hasApiDocApiRoute) {
            mountBuiltinStaticFileRoute()
        }

        apiRoutes.forEach { route ->
            val handler = routeHandlerFactory.getRouteHandler(route.method, route.path)
                ?: throw Exception("${routeHandlerFactory.javaClass.name} 未生成 ${route.method.name()} ${route.path} 的路由处理函数")
            mainRouter.route(route.path).method(route.method).handler(handler)
        }
    }

    fun createHttpServer(options: HttpServerOptions? = null): HttpServer {
        val httpServerOptions = options ?: this.httpServerOptionsFromAppConfig()

        val httpServer = vertx.createHttpServer(httpServerOptions)

        httpServer.requestHandler {
//            try {
//                // 排除 /builtinstatic/* , 该 path 是约定专门用于处理静态文件的
//                if (it.path()!!.startsWith("/builtinstatic/").not()) {
//                    // enable chunked responses because we will be adding data as
//                    // we execute over other handlers. This is only required once and
//                    // only if several handlers do output.
//                    it.response().isChunked = true
//
//                    val contentType = it.getHeader(HttpHeaderNames.CONTENT_TYPE)
//                    if (contentType.isNullOrBlank()
//                            .not() && it.method() == HttpMethod.POST && HttpUtils.isValidMultipartContentType(
//                            it.getHeader(
//                                HttpHeaderNames.CONTENT_TYPE
//                            )
//                        )
//                    ) {
//                        it.isExpectMultipart = true
//                    }
//                }
//
//                mainRouter.handle(it)
//            } catch (ex: Exception) {
//                it.response().end("${ex.message}\n\n${ExceptionUtil.exceptionChainToString(ex)}")
//            }

            mainRouter.handle(it)
        }

        return httpServer
    }

    fun regOnStartHandler(priority: Int = 100, block: () -> Unit): Application {
        val handlerList = if (startHandlers.containsKey(priority)) {
            startHandlers[priority]!!
        } else {
            startHandlers[priority] = mutableListOf()
            startHandlers[priority]!!
        }

        handlerList.add(block)
        return this
    }

    fun regOnStopHandler(priority: Int = 100, block: () -> Unit): Application {
        val handlerList = if (stopHandlers.containsKey(priority)) {
            stopHandlers[priority]!!
        } else {
            stopHandlers[priority] = mutableListOf()
            stopHandlers[priority]!!
        }

        handlerList.add(block)
        return this
    }

    private fun buildVertxOptions(): VertxOptions {
        try {
            val configContent = config.getConfig("app.vertx.options").root().unwrapped().toShortJson()

            val jsonOpts = JsonObject(configContent)
            val opts = VertxOptions(jsonOpts)
            opts.setPreferNativeTransport(true)

            // 需要修正 clusterHost, 不然不同主机节点之间的 EventBus 不会互通
            val hostIp = InetAddress.getLocalHost().hostAddress
            // conf/vertxOptions.json 文件里 如果有配置 clusterHost, 则以配置文件的为有效
            // 否则, 以获取到的主机的IP地址为 clusterHost
            // 如果获取不到主机的IP地址, 则继续使用默认的 localhost
            if (jsonOpts.containsKey("clusterHost").not() && hostIp.isNullOrBlank().not()) {
                // 配置文件中不包含 clusterHost 配置项, 并且获取到的主机IP不为空
                opts.eventBusOptions.host = hostIp
            }
            return opts
        } catch (ex: Exception) {
            throw RuntimeException("Failed to create vertx options: ${ex.message}")
        }
    }

    private fun httpServerOptionsFromAppConfig(): HttpServerOptions {
        val httpCfg = config.getConfig("app.httpServer.httpOptions") // 资源文件里的 reference.conf 包含默认配置,所以该configPath必然存在

        val cfgMap = httpCfg.root().map { Pair<String, Any>(it.key, it.value.unwrapped()) }.toMap().toMutableMap()
        val httpOptionJson = JsonObject(cfgMap)
        httpOptionJson.put("host", config.getString("app.httpServer.host"))
        httpOptionJson.put("port", config.getInt("app.httpServer.port"))

        val httpServerOptions = HttpServerOptions(httpOptionJson)
        if (SystemInfo().isLinux) {
            // Vert.x can run with native transports (when available) on BSD (OSX) and Linux:
            // 参考: https://vertx.io/docs/vertx-core/kotlin/#_native_transports
            httpServerOptions.isTcpFastOpen = config.getBoolean("app.httpServer.networkOptions.tcpFastOpen")
            httpServerOptions.isTcpCork = config.getBoolean("app.httpServer.networkOptions.tcpCork")
            httpServerOptions.isTcpQuickAck = config.getBoolean("app.httpServer.networkOptions.tcpQuickAck")
            httpServerOptions.isReusePort = config.getBoolean("app.httpServer.networkOptions.reusePort")
        }
        if (SystemInfo().isMacOsX) {
            httpServerOptions.isReusePort = config.getBoolean("app.httpServer.networkOptions.reusePort")
        }

        httpServerOptions.maxWebSocketFrameSize = config.getInt("app.httpServer.webSocket.maxWebSocketFrameSize")
        httpServerOptions.maxWebSocketMessageSize = config.getInt("app.httpServer.webSocket.maxWebSocketMessageSize")

        return httpServerOptions
    }

    private fun bodyHandlerOptions(): BodyHandlerOptions {
        return BodyHandlerOptions().apply {
            this.bodyLimit = config.getLong("app.httpServer.bodyHandler.bodyLimit")
            this.mergeFormAttributes = config.getBoolean("app.httpServer.bodyHandler.mergeFormAttributes")
            this.deleteUploadedFilesOnEnd = config.getBoolean("app.httpServer.bodyHandler.deleteUploadedFilesOnEnd")
            this.uploadsDirectory =
                filePathJoin(app_home_dir, config.getString("app.httpServer.bodyHandler.uploadsDirectory"))
        }
    }

    private fun queryPid(): Long {
        return ManagementFactory.getRuntimeMXBean().name.split("@")[0].toLong()
    }

    private fun writePidFile() {
        val pidFilePath = System.getProperty("pidfile.path")
        if (!pidFilePath.isNullOrBlank()) {
            FileUtil.writeString(pidFilePath, queryPid().toString())
        }
    }

    private fun File.hasFile(path: String): Boolean {
        val fullPath = FileNameUtil.concat(this.path, path)
        return File(fullPath).exists()
    }

    val workerDispatcher: CoroutineDispatcher by lazy {
        val factory = Class.forName(config.getString("app.httpServer.dispatcher.factory")).getDeclaredConstructor()
            .newInstance() as IDispatcherFactory
        factory.build()
    }

    /// CoroutineScope for http server
    val workerScope: CoroutineScope by lazy {
//        CoroutineScope(workerDispatcher)
        CoroutineScope(SupervisorJob() + workerDispatcher)
    }

}
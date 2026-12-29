<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Explyt Spring Changelog

## [Unreleased]

### Spring Core
- fix: Project auto-configuration beans are included in the static model while ordinary imports remain excluded (#884).
- feat: Class names in AutoConfiguration.imports files are navigable.
- fix: The resource inspection skips classpath wildcard patterns instead of throwing on Windows or offering to create a file with a wildcard in its name (#917).
- fix: Library bean navigation works without an imported native context and finds application-provided injection and implementation targets in the static model (#909).
- fix: The `@Profile` inspection reports empty Kotlin string literals and highlights the offending token in malformed Kotlin profile expressions (#849)
- fix: Editing a Java `static final` field with no name now invalidates the Spring model without throwing an exception (#890)
- fix: Autowiring inspection and bean navigation resolve inherited `@Autowired` fields and setter parameters against the concrete bean subclasses, including generic type arguments and subclasses in consuming modules (#877)
- fix: Code Cleanup normalizes keys in `application.yml` and `application.properties` that match a metadata or `@ConfigurationProperties` name by relaxed spelling. It skips indexed and map entries, duplicate relaxed names in the same file, YAML keys affected by aliases or enclosed by a mapping with a merge key (`<<`), and renames that would edit other files; deprecated-key replacements, removals and file creation stay manual (#894)
- feat: A placeholder such as `${EXPLYT_SERVER_HOST:0.0.0.0}` whose variable is the relaxed-binding name of its own key is shown as unused in `application.properties` and `application.yml`; a plain default can replace it, also in Code Cleanup. Bootstrap keys such as `spring.config.import` are not reported, and defaults that could change the value keep the placeholder (#395)
- feat: The redundant environment-placeholder inspection also recognizes Spring Boot's legacy underscore-preserving variable names (such as `EXPLYT_SERVER_READ_TIMEOUT` for `explyt.server.read-timeout`) on Boot 2.0+ (#904)
- fix: Dotted keys of enum-valued configuration maps remain one scalar map key for navigation, highlighting and completion (#856)
- fix: Kotlin Spring beans that the all-open compiler plugin opens (`kotlin("plugin.spring")`, also applied through a version-catalog alias) are no longer reported as final, and the "must be overridable" message reads correctly (#846)
- fix: Typing in a Java `static final` field while the IDE indexes no longer throws `IndexNotReadyException` (#833)
- fix: Keys of a `Map<String, String>` property such as `spring.jpa.properties.hibernate.show_sql` are read as one key, as Spring Boot binds them: they navigate to the Hibernate setting they name and are highlighted as map keys, which relaxed binding does not apply to (#855)
- fix: Attaching an Explyt Spring project from the file chooser no longer fails with "Read access is allowed from inside read-action only" (#844)
- feat: Report an empty `@Profile` array, which fails Spring startup with "Must specify at least one profile expression" (#845)
- fix: Debugging a Spring application on IntelliJ IDEA 2026.3 no longer fails with a read-access error, and the debugger's `JAVA_TOOL_OPTIONS` cleanup works when the run configuration's environment is read-only (#888, #891)
- fix: Event publisher and listener gutters search every module of the Spring application the code can run in and the libraries of those modules, so a listener in a sibling module of the same application is found; they reach `publishEvent` calls in attached library sources and listeners declared in libraries (#872)
- fix: The event publisher gutter on a listener lists only real `publishEvent` calls and no longer points at the event class when Spring or a library publishes the event from code without attached sources; for example, an `ApplicationReadyEvent` listener without spring-boot sources shows no target (#872)
- feat: The registry key `explyt.spring.gutter.events.withJetBrainsSpring` shows the Explyt event publisher and listener gutters next to those of the JetBrains Spring plugin in IntelliJ IDEA Ultimate, which otherwise hides them (#872)

### Spring Data
- fix: An anonymous implementation of a Spring Data repository no longer breaks repository bean discovery in its module, and implementation classes are no longer listed as repository beans (#834)

### Spring Web
- feat: Endpoints hides details by default. Use Show details, double-click an endpoint, or press Enter. The plugin remembers your choice per project (#896).
- fix: Run in Swagger uses the current Spring method or controller mapping when invoked, rather than the mapping captured when the gutter appeared.
- feat: OpenAPI JSON and YAML use the same document model, with multiline descriptions and richer schemas for nested, inherited, and recursive types.
- feat: Run in Swagger supports HTTP Exchange and uses current mappings for JAX-RS and Retrofit previews. Existing endpoint navigation is unchanged.
- fix: Endpoint search and URL references no longer fail on a path variable whose regex contains `?` or braces, such as `{name:.+?}`; the variable's regex itself is not checked (#889)
- fix: Reformatting or replacing text in an OpenAPI file with the preview open no longer fails; the file is saved once after the change (#835)
- fix: An `.http` file opened from a jar no longer fails; the run gutter and runner panel are offered only for files on disk (#836)
- feat: The Endpoints tool window shows the selected endpoint's contract: parameters with their binding source, requiredness and defaults, media types and the response as Jackson writes it, each row navigating to its source (#486)
- feat: The Endpoints tool window shows the selected endpoint's call chain: the methods it reaches by layer, external calls and proxy annotations with the self-invocation rule, each row navigating to its source (#486)

### MCP tools for AI agents
- feat: New MCP tool `explyt_sync_spring_native_context` refreshes the Native Context snapshot that the bean tools read and reports when it was captured (#852)

## [262.35.123] - 2026-10-28

This release is the last one for IntelliJ IDEA 2024.2 and 2024.3. Later releases support IntelliJ IDEA 2025.1 and newer.

### Bean model that matches the running application
- Bean conditions follow Spring Boot: `@ConditionalOnProperty` (also repeated, `matchIfMissing`, `${VAR:default}`), `@ConditionalOnBooleanProperty`, composed conditions and conditions on library classes are evaluated as Boot evaluates them (#496, #672, #759)
- Web conditions follow Boot's web application type: servlet, reactive and client-only applications are told apart, and `spring.main.web-application-type` is honoured (#496)
- Profiles work as in Spring: `@Profile` values are alternatives, constants are read by value, and `spring.profiles.group` activates its member profiles (#548, #562, #529)
- Beans that a profile turns off stay visible as inactive beans with their reason, in Search Everywhere and in the MCP bean tools (#634)
- Library `@Controller` and `@Service` classes are beans only when a component scan covers them (#645)
- A class registered by `@Import` or `@EnableConfigurationProperties` follows the conditions of the configuration that registers it; a plain `@ConfigurationProperties` class is a bean only when `@EnableConfigurationProperties` or `@ConfigurationPropertiesScan` registers it, and a component also listed in `@EnableConfigurationProperties` is two beans, as in Spring (#496, #741, #782)
- Bean names follow Spring's generator: `URLService` and `ABTestController` keep their names, nested classes are named `outer.Inner`, and beans registered by `@Import` or `@EnableConfigurationProperties` get the fully qualified names Spring gives them (#758, #781)
- `@Bean(name = …)`, composed `@Bean` annotations and covariant `@Bean` overrides give the bean name and type Spring gives (#506, #592, #594, #680)
- A component scan declared in a dependency module, a default-package application and an `@EnableAutoConfiguration` application now give the correct beans, and an application in test sources no longer widens the beans of production code (#495, #710, #532, #772)
- Starters that are only on the application's runtime classpath, such as `runtimeOnly` dependencies, contribute their beans, so injecting them no longer reports "No beans" (#780)
- MyBatis mappers (`@MapperScan`, `@Mapper`) and Spring Integration `@MessagingGateway` interfaces are beans (#598)
- Injection points with type arguments find beans whose arguments come from a supertype, such as a `@Bean TestGenericV1` for `TestGeneric<String>`, also inside `List`, `Optional`, `ObjectProvider` and `Map`, in bean gutters, the autowiring inspection and `explyt_find_spring_bean` (#799)

### New inspections and quick fixes
- Bean name collisions that fail startup: two `@Bean` methods with the same bean name on Spring Framework 6.2 and later, and a `@Bean` method overridden across two registered configurations (#597, #668, #686, #689, #698, #714)
- A composed `@Bean` name that conflicts with its meta-annotation and fails startup on Spring Framework 6 (#632)
- A stereotype annotation on an abstract class that Spring does not register, with a quick fix (#601)
- A `@Controller` or `@RestController` value that looks like a request path, with a quick fix that moves it to `@RequestMapping` (#534)
- An Actuator endpoint extended by more than one `@EndpointWebExtension`, which fails startup (#655)
- Spring Boot 3.4 and 3.5 `@MockBean` and `@SpyBean` deprecation, with a quick fix to `@MockitoBean` and `@MockitoSpyBean`
- Spring Boot 3 `management.endpoint.httptrace.*` keys, with a quick fix to `httpexchanges`
- An enum configuration value or a hint value that is not in Spring's recommended spelling, with a quick fix
- Fewer false errors: bean-name checks in `@Lookup`, `@DependsOn`, cache annotations and `@WithUserDetails` skip classes that Spring does not register (#783)

### Endpoints and HTTP
- Spring Explyt installs in IDEs without the JCEF module (e.g. Android Studio); the OpenAPI preview, its "Run in Swagger" and "Open in UI" gutters, and Spring Initializr wizard are available only where JCEF is present (#817)
- The Endpoints tool window lists the built-in Actuator endpoints (`health`, `info`, `metrics` and others) next to project endpoints, with exposure and access as Boot reads them (#476, #512, #315)
- Find an endpoint from a URL that you paste from a browser, a log or a curl command (#453)
- Functional routes: `router { }`, WebMvc.fn, Java `RouterFunctions` builders, nested `path()` and `nest()` prefixes and verb predicates are listed as Spring serves them (#415, #580, #606, #627)
- Request mappings declared on an implemented interface or a superclass, composed mapping annotations and property placeholders in paths are resolved, and a path taken from a constant updates when you edit the constant (#533, #651, #672, #451)
- "Run in Swagger" and the HTTP client use the context path, servlet path and server port that the application declares, also through nested placeholders (#451, #779)
- MockMvc, WebTestClient and RestClient requests in tests are found as endpoint usages, also for URLs built from templates and URI builders (#463, #467, #497)
- OpenAPI 3.2 support, refreshed OpenAPI 3.0 and 3.1 schemas, Swagger UI 5.32.15 and a working OAuth2 Authorize flow in the preview
- "Generate OpenApi Doc" adds missing operations and keeps the documented ones (#640, #641, #662)

### Configuration properties
- Navigation works through list indexes, map keys in bracket notation and constructor-bound properties (#383, #384, #396, #471)
- Enum values are accepted and completed in any relaxed spelling (`request-headers` for `REQUEST_HEADERS`)
- Fewer false errors: keys used in any Spring annotation placeholder, in several files or from a test module are resolved (#118, #380, #381, #570)
- `logging.level.<name>` navigates to the logger package or class and to logging groups
- The spellchecker no longer flags Spring's declared key segments (#363)

### Events
- Navigate from a listener to events that Spring and libraries publish, such as `ApplicationReadyEvent` and `AuthenticationSuccessEvent` (#426, #427, #431)

### Native Context Mode
- Link a Gradle `bootRun` run configuration (#376)
- Sync failures name the class that is missing, and broken project links heal themselves
- A sync started before the module has a JDK, for example while the build is still being imported, fails at once with a message naming the module instead of an IDE error and a stalled sync

### MCP tools for AI agents
- New `explyt_find_spring_bean` tells an agent which bean Spring injects at a field or a constructor parameter
- Endpoint contracts describe the JSON that Jackson writes: polymorphic types, Spring Data `Page`, HATEOAS models, naming strategies and enums (#557, #639)
- `explyt_trace_spring_call_chain` shows the tests that a change breaks and the `@Transactional` and `@Async` advice around each method (#452)
- All tools page their answers within a character budget, with a page revision that stays stable while you edit unrelated files, and report built-in Actuator endpoints with exposure and access (#635)

### Performance and stability
- Fewer UI freezes when a project opens, when a run configuration is selected and on the first action after startup (#294, #307)
- Faster highlighting of `application.yaml` and `.properties` files
- Gradle `gradlew` and `mvnw` are executable in projects generated through Spring Initializr (#60)
- Compatible with IntelliJ IDEA 2026.3: endpoint actions and the configuration metadata intention no longer depend on classes that 2026.3 removes

## 262.34.101 - 2026-08-19

### Spring Core
- fix: Keep renamed Spring Boot run configurations linked without ambiguous fallback (#229) (#279)
- fix: Keep Kotlin top-level `main()` projects linked when the stored run configuration name no longer exists (#229)
- fix: Restore Spring project links when a run configuration is renamed or replaced outside the IDE, such as by a version-control update (#229)
- fix: Hide the Beans Search Everywhere tab outside Spring Boot projects without blocking EDT (#233) (#240) (#279)
- fix: Anchor inherited autowired inspection problems (#234) (#241)
- fix: Prevent cyclic inherited-autowiring traversal from hanging inspection analysis (#279)
- fix: Avoid invalid TextRange in `@Value` reference provider (#236) (#238)
- fix: Handle transient PSI file text mismatch in bean search (#232) (#243)
- fix: Do not require `@ConstructorBinding` in Spring Boot 3 (#252)
- feat: Add `Copy Full Property Path` and `Copy as Environment Variable` actions for properties/YAML (#266)
- feat: Hide duplicate Explyt line markers and Related Symbol targets when IntelliJ IDEA Ultimate provides Spring support (#269) (#279)
- feat: Add Spring Boot 3 configuration property migration inspection (#254)
- feat: Add an in-IDE feedback nudge for engaged users (#250)
- fix: Validate literal collection elements alongside unresolved placeholders (#247) (#279)
- feat: Migrate Actuator `httptrace` exposure to `httpexchanges` in Spring Boot 3 (#256)
- fix: Avoid EDT work while searching Spring beans (#249)
- feat: Add Spring Boot 4 configuration property migration inspection (#257)
- feat: Migrate Actuator endpoint `@Nullable` to JSpecify in Spring Boot 4 (#264)
- feat: Warn when a Spring bean injected into a Spring Boot 3 `@ConfigurationProperties` constructor lacks `@Autowired` (#255)
- feat: Migrate `@MockBean` and `@SpyBean` to `@MockitoBean` and `@MockitoSpyBean` in Spring Boot 4 (#258) (#270)
- feat: Migrate `BootstrapRegistry` and `BootstrapContext` imports for Spring Boot 4 (#261)
- feat: Warn when `@SpringBootTest` lacks Web Test Client auto-configuration in Spring Boot 4 (#260)
- feat: Migrate `@EntityScan` import for Spring Boot 4 (#259)
- feat: Migrate `TestRestTemplate` import for Spring Boot 4 (#262)
- feat: Migrate `@JsonComponent` and `@JsonMixin` to `@JacksonComponent` and `@JacksonMixin` in Spring Boot 4 (#263)
- fix: Close the quoted placeholder in the Spring Boot 4 property migration message (#272)
- feat: Add Jakarta namespace migration inspection (`javax` to `jakarta`) (#253)
- feat: Warn on Jackson 2 `ObjectMapper` injection in Spring Boot 4 (#246) (#273)
- fix: Harden Spring Boot 3/4 migration inspections and quick-fixes for Java, Kotlin, unresolved imports, YAML sequences, and module scopes (#279)
- fix: Resolve list/map element property keys below digit-boundary names such as `s3Logs` (#271)
- fix: Resolve Kotlin `const val` package names in component-scan annotations
- fix: Resolve `@Value` placeholder keys whose default is a SpEL or nested placeholder expression, such as `${my.key:#{null}}`
- fix: Resolve property keys consumed only from a dependency module (#276)

### Spring Data
- fix: Fail closed on stale PSI in SQL injector (#235) (#242)

### Spring Web
- fix: EDT while navigation (#227)
- fix: Load HTTP environment JSON PSI asynchronously off EDT (#237) (#239) (#279)

### Spring MCP
- fix: Paginate `explyt_get_spring_http_endpoints` results and preserve total-count metadata (#244) (#279)
- fix: Keep MCP tools working on Kotlin light and synthetic PSI without a source range, omitting `line` when no declaration can be pointed at (#281)

### Other
- ci: Pin the Sentry release action and restrict release-job permissions (#230) (#279)
- ci: Ignore PLUGIN_STRUCTURE_WARNINGS
- chore: Configure Plugin Verifier
- chore: Finish migrating shipped resources to Apache-2.0 (#208) (#279)
- docs: Update README and plugin description
- docs: Update issue/PR templates and contributing guide
- docs: Add AI Agent documentation
- chore: Support IntelliJ Platform 2026.2 (262)
- fix: Replace internal plugin-manager APIs with `PluginDetailsService` to unblock 2026.2 plugin verification

## 261.33.80 - 2026-04-28

### Spring Core
- feat: 261 spring boot support (#217)
- feat: Spring Mock/Spy beans in test #209 (#211)
- fix: Redundant line marker under `@Value` constructor (#210)

### Spring Initializr
- fix: Spring Init (#218)

### Spring MCP
- feat: MCP Tool `explyt_get_spring_data_entities` (#222)
- feat: MCP Tools `explyt_get_spring_http_endpoints` and `explyt_get_spring_endpoint_contract` (#221)
- feat: MCP Tool `explyt_trace_spring_call_chain` (#220)
- feat: MCP Tool `explyt_find_spring_endpoint` (#219)

### Other
- fix: EDT #213 (#214)
- chore: Support 261 (#192)
- chore: Prepare release 33
- chore: Migrate Sentry (#215)
- chore: Add tests with TypeChecks
- chore: Update plugin versions in GitHub Workflows
- chore: Add information about MCP into README files
- chore: Fix outdated URL
- docs: Add tags to the urls

## 253.32.71 - 2026-01-31

### Spring Core

- feat: Show EventListeners in endpoint tool
  window [#181](https://github.com/explyt/spring-plugin/issues/181#issuecomment-4021542501)
- feat: Support method beans from @Import annotation [#189](https://github.com/explyt/spring-plugin/issues/189)
- fix: support ResourceLoader bean [#190](https://github.com/explyt/spring-plugin/issues/190)
- fix: StackOverflowError in ExplytPsiUtil [#196](https://github.com/explyt/spring-plugin/issues/196)
- fix: Error during ranges calculation in yaml annotator [#173](https://github.com/explyt/spring-plugin/issues/173)

### Spring Test

- fix: Test beans inspections [#183](https://github.com/explyt/spring-plugin/issues/183)

### Spring Core/Boot

- feat: Kotlin: Quick-fix for data class @ConfigurationProperties without
  `@ConstructorBinding` [#31](https://github.com/explyt/spring-plugin/issues/31)

## 253.31.58 - 2026-01-31

### Spring AI

- feat: Spring AI Tools for bundled [MCP Server plugin](https://plugins.jetbrains.com/plugin/26071-mcp-server)

### Spring Core/Boot

- feat: Kotlin: Quick-fix for data class @ConfigurationProperties without `@ConstructorBinding` [#31](https://github.com/explyt/spring-plugin/issues/31)
- fix: Slow operation in EDT [#154](https://github.com/explyt/spring-plugin/issues/154)
- fix: ConfigurationProperties for kotlin inspection [#163](https://github.com/explyt/spring-plugin/issues/163)
- fix: PathVariable in Class URL [#161](https://github.com/explyt/spring-plugin/issues/161)
- fix: Events for @TransactionalEventListener [PR](https://github.com/explyt/spring-plugin/pull/179)
- fix: Bean Autowired gutter icon for lombok

## 253.30.53 - 2025-12-22

### Spring Core/Boot

- feat: [Endpoints](https://github.com/explyt/spring-plugin/pull/143#issuecomment-3641799841) support for message brokers and Spring Boot (demo video)
- feat: Added Spring Aspect nodes to the Explyt Spring
  [Tool Window](https://github.com/explyt/spring-plugin/pull/151#issuecomment-3641786335) (demo video)
- feat: Properties converter between `.yml` and `.properties`. [#153](https://github.com/explyt/spring-plugin/pull/153)
- fix: `@ConfigurationProperties` quick-fix improvements. [details](https://github.com/explyt/spring-plugin/pull/153#issuecomment-3664193934) (demo video)
- fix: Redundant property inspection and gutter icon behavior. [Issue](https://github.com/explyt/spring-plugin/issues/114)
- fix: Kotlin template string inspection for `@PathVariable`. [Issue](https://github.com/explyt/spring-plugin/issues/142)
- fix: YAML kebab-case quick fix. [Issue](https://github.com/explyt/spring-plugin/issues/147)

### Spring Data

- feat: Spring Data 4.0 [AOT navigation](https://github.com/explyt/spring-plugin/pull/148#issuecomment-3641770937) from
  repository methods (demo video).

### Spring Debugger

- feat: [Support](https://storage.yandexcloud.net/explyt-web/videos/spring-wiki/debugger/spring-debug-old.mp4) for IntelliJ IDEA versions 241 / 242 (demo video).

## 252.29.43 - 2025-11-24

### Spring Core/Boot

- fix: load beans by -javaagent on [Windows](https://github.com/explyt/spring-plugin/issues/125)
- feat: multi context [support](https://github.com/explyt/spring-plugin/issues/116)

### Docker

- fix: improve 'env' variables [completions](https://github.com/explyt/spring-plugin/issues/119)
- feat: support 'env' completions in k8s.yml files

### Spring Web

- fix: [improve](https://github.com/explyt/spring-plugin/issues/115) @PathVariable support. Regexp & QuickFixes

## 252.28.37 - 2025-11-05

### Spring Core/Boot
- fix: configuration properties field should not be autowired

### Spring Initialzr
- fix: download indicator exception

### Spring Debugger
- feat: Spring Remote Debugger

### Docker 
- feat: env variables completion in docker compose files

### SQL
- feat: introduce basic SQL DML support (no plugin required)

### Other
- chore: Update plugin name to Spring Explyt
- fix: Remove internal API usages and access to FUS 

## 252.27.26 - 2025-10-02

### Spring Core/Boot
- fix: log pattern error & additional bean search
- fix: Race error in case if several inspections were started at once

### Spring AI
- feat: AI add action Entity to DB Script

### Spring Data
- feat: JDBC client inspections (#68)

### Spring Debugger
- feat: Spring Debugger runtime property - code vision
- feat: Spring Debugger show server Web URL in console
- chore: Update debugger hint icon

## 252.26.18 - 2025-09-18

### Spring Core/Boot
- feat: Support Spring 7: Bean Registrar

### Spring AI
- fix: ai prompts

### Spring Data
- feat: JDBC client params navigation & inspections

## 252.25.15 - 2025-09-05

### Spring AI 
- feat: Explyt AI integration

### Spring Core/Boot
- feat: library beans DI support
- feat: Scheduled cron's zone attribute support 
- fix: Property definition inspection 
- fix: property cache (#74)
- fix: ConditionalOnMissingBeanStrategy - method from the same class (#76)

### Spring Data
- JPA generate equals & hashCode methods

### Spring Web / OpenApi
- fix: Spring web parse url

### Spring Debugger
- Improve spring debugger node

## 252.24.11 - 2025-08-15

### Spring Core/Boot
- Add an icon to the "Mark directory as Spring Configuration Root" action
- fix: Maps with string key/value in properties wasn't resolved
- fix: settings ref for agent mode #59
- fix: various EDT issues

### Spring Web / OpenApi
- fix: Use the correct server port

### HttpClient
- feat: HTTP completion in .http files

### Spring Debugger
- feat: revert gradle configuration after debug
- fix: remove setStoreExternally for debugger
- fix: Debugger run configuration - empty map is immutable

### Other
- fix: 252 only! remove same warnings (#61)

## 252.23.8 - 2025-08-05

### Spring Core/Boot
- feat: Spring Debugger
- feat: Mark/unmark folder as Spring Configuration Root 
- fix: Invalid references when there are comment and placeholder arguments (#47)
- fix: Only first object referenced without warning in properties for fields with the same type in @ConfigurationProperties
- fix: Various bug fixes

### Spring Web / OpenApi
- feat: Support latest OpenApi in swagger-ui (#50)

### Spring Data
- feat: Mark some strings as SQL (#54)

### Other
- fix: Error reporting issues
- fix: Invalid injection host exception (#51)
- chore: support 252

## 251.22.6 - 2025-06-09

### Quarkus
- feat: Detect Quarkus endpoints in the Endpoint panel
- fix: Various bug fixes

### Spring Core/Boot
- fix: Minor fixes

### Other
- feat: Add Spring tool for the Explyt AI platform
- fix: GlitchTip error reporting

## 251.1.15986533443 - 2025-07-01

### Quarkus
- Feature: Support Quarkus DI (#34)

### Spring Core/Boot
- feat: application.yaml enum key error (#32)

### Spring Initializr
- fix: since 2025.1 (251) DownloadHandler in JCefBrowser does not work (#35)
- chore: display verbose errors while Spring Project creation

### Other
- feat: 2025.2 (252) initial support
- chore: migrate from sentry to glichtip

## 251.1.3531 - 2025-04-17

### Spring Core/Boot
- Added: SPI bean navigation support (#29)
- Added: Support properties mapped to Map<Enum, V> (#28)
- Fixed: generic bean navigation for beans with java fragments
- Fixed: escape command line to start javaagent

### Spring Web / OpenApi
- Added: add to an openapi file all possible servers and ports from configs
- Fixed: optimize endpoints search
- Fixed: optimize editing of temporal openapi files

### Other
- HttpClient: added variable and line comment support in http files. (#26)
- Improve test build

## 243.1.3438 - 2025-03-25

### Spring Core/Boot
- Added: migrate agent to declarative-bytecode-patcher

### Other
- Fixed: various bugfixes

## 243.1.3391 - 2025-03-14

### Spring Core/Boot
- Added: use -javaagent for getting spring context

### Http Client
- Added: Baseline HTTP parser + lexer + syntax highlighter. (#23)

### Spring Data
- Fixed: sql was tried to be injected in invalid places 

## 243.1.3351 - 2025-02-20

### Spring Data
- Added: Support inject sql to `sql` named parameter functions (#16) 

## 243.1.3333 - 2025-02-11

### Spring Core/Boot

- Added: rename property for @ConfigurationProperties class methods (java) or constructor parameters (kotlin)
- Added: completion for Hibernate settings in configuration property
- Added: in properties/yaml completion for map value
- Fixed: rename property name in properties/yaml files and @Value
- Fixed: configuration: show comment for property from field in case of missing setter method
- Fixed: configuration: no property linemarkers for java record `@ConfigurationProperties`

### Spring Web / OpenAPI

- Added: Retrofit run linemarker (spec generation)
- Added: Retrofit endpoint actions
- Fixed: Endpoint's RunLinemarker is always available, removed `Run in Swagger` action from endpoint's actions
- Added: JAX-RS run linemarker (spec generation)
- Added: JAX-RS endpoint actions
- Added: Endpoint Tool Window shows JAX-RS endpoints
- Fixed: Openapi spec generation supports MultipartFile usage
- Added: HttpExchange endpoint actions
- Added: Endpoint Tool Window shows HttpExchange endpoints
- Fixed: `Generate OpenApi Doc` intention - create dir 'resources' if it does not exist
- Added Inspection: `Unknown reference` for openapi `$ref` (yaml, json)

### Other

- Added: Spring Boot Panel: Generate special starter code to connect the panel to scan project beans for complex projects
- Added: Support 'http' and 'rest' file extensions
- Added: Ability to specify cli runner (like JetBrains HttpClient or HttpYac) to execute http-scripts and other RFC 2616 scripts
- Added: Linemarkers in 'http' and 'rest' to execute statement

## 243.1.3155 - 2025-01-17

### Spring Core/Boot

- Fixed: Properties: quick-fix to kebab-case didn't work
- Fixed: Show correct linemarkers in library files with an enabled Spring Boot panel. 

### Spring Web / OpenAPI

- Added: Swagger is able to download a picture or binary file
- Fixed: Navigation from endpoint to MockMvc usage (kotlin)
- Chore: Now swagger uses JCEF browser through HttpClient
- Fixed: Navigation between MockMvc urls for a new version of MockMvc library
- Added: Use localhost as default server if server wasn't set in an OpenAPI file

### Other

- Added: Kotlin Run Configuration can be linked to Explyt Spring Boot Panel
- Added: Show progress while collecting project's endpoints in the Spring Endpoints panel 
- Added: Sync project with the Explyt Spring Boot panel using linemarker on @SpringBootApplication

## 243.1.3083 - 2024-12-29

### Spring Core/Boot

- Added: support for syntax highlighting in application.yaml and application.properties
- Added: completion/reference in property starting with logging.level
- Fixed: inspection kebab-case false positive for logging level property
- Fixed: fix inspection resource in tests (#15)

### Spring Web / OpenAPI

- Added: Action `Generate OpenApi Specification` for project
- Added: Run in Swagger action for Controller/FeignClient
- Added: Generate requestBody as custom type schema for Run controller/endpoint action
- Added: Another design for Spring Endpoints, new Line Marker icons
- Added: Generation of Http Client and OpenApi spec using cURL

### Other

- Added: Auto Configurations and Message Brokers folders to Spring Explyt View
- Fixed: stack overflow on jpql file find in EntityAttributeSearcher

## 243.1.2927 - 2024-12-16

### Spring Core/Boot

- Added: completion in property for field with type Resource the class with @ConfigurationProperties
- Fixed: support in property for boolean starting with "is"
- Fixed: reference in property Relaxed Binding
- Fixed: reference in property for Map values
- Fixed: include in search for class-reference not only compile dependencies, but runtime as well
- Fixed: The ExplytSpringBoot settings lead to the incorrect direction (#13)
- Fixed: inspection for fields and methods super classes (#14)

### Spring Web / OpenAPI

- Fixed: Removed navigation from endpoint to openapi path
- Added: Run in Swagger endpoint action
- Added: Generate OpenAPI from coRouter function (#10)
- Added: Floating button for refresh ExplytSpringBoot panel
- Added: Generate Spring MVC controller method by url in Generate intention

## 243.1.2801 - 2024-12-01

### Spring Core/Boot

- Added: Line Markers in library files
- Fixed: Improve Yaml/properties completion

### Other

- Added: User usage statistics gathering

## 243.1.2727 - 2024-11-23

### Spring Core/Boot

- Added: @EnableConfigurationProperties annotation marks @ConfigurationProperties as beans
- Added: Inspection and QuickFix checks if @ConfigurationProperties class is correctly configured
- Fixed: Yaml property value completion doesn't work (#9)

### OpenAPI

- Fixed: backward navigation to `$ref` usage
- Added: endpoint linemarker suggests openapi generation when there is no place to navigate to (#12)
- Added: intention to generate description from controller endpoint

### Other

- Fixed: fix EDT while editing json schema files

## 243.1.2662 - 2024-11-15

### Spring Core/Boot

- Added: completion and inspection in `additional-metadata.json`
- Added: native SQL support integration with Database Navigator
- Added: schema to additional configuration metadata
- Fixed: inspection kebab-case in properties for Map
- Fixed: navigate in properties for Map
- Fixed: inserting one parameter instead of several
- Fixed: wrong bean method navigation
- Fixed: Don't warn about kebab case for property values
- Fixed: profile change (#6)
- Fixed: Bug: bean line marker native fix
- Fixed: Inspection SpringBeanIncorrectAutowiringInspection false positive ConfigurationProperties
- Fixed: Property navigation from application.properties from tests
- Fixed: module AlreadyDisposedExceptional

### Other

- Prepare code configurations for open source
- Fixed: incorrect CachedValue use for ConfigurationPropertyDataRetriever
- Support 243 idea plugin sdk
- Enable K2 support mode

### Spring Web/MVC

- Show/hide the Explyt Endpoints if the project has/does a web dependencies
- Fixed: in Explyt Endpoints show in path one slash (not empty path)
- Fixed: in Explyt Endpoints not show empty list
- Fixed: gutter calculation for coRouter route

### OpenAPI

- Fixed: inspection for OpenAPI version 

## 242.1.2334 - 2024-10-29

### Spring Web/MVC

- Added ToolWindow with endpoints
- Added inspection for @LoadBalanced annotation in the FeignClient interface
- Fixed: Inspection in @ConfigurationProperties with @ConstructorBinding is in use, by binding to the constructor
  parameters
- Fixed: PatternSyntaxException while parsing controller
- Added endpoint loaders for FeignClient, RestClient, and WebClients

### OpenAPI

- Added inspection for a supported version of OpenApi
- Added completion in OpenAPI specification
- Automatically apply OpenAPI JSON schema (Specification 3.0.0/3.1.0)
- Supported dark theme for SwaggerUI panel
- Added navigation from OpenAPI http request to preview (SwaggerUI panel)
- Added OpenAPI files preview (SwaggerUI panel)
- Added OpenAPI `$ref` navigation and completion for .yaml/.json formats
- Added endpoint loaders for OpenAPI
- Added special icons for OpenAPI files
- Fixed: Dismiss Ultimate promo bar for OpenAPI files

### Spring Core/Boot

- Added the Spring Native Beans panel for Spring Boot applications
- Added support Spring Boot versions before 2.4.0 via explyt.spring.native.old flag
- Added icon for a configuration file for Spring Boot application
- Added reference to package from annotation parameters with names `basePackages`, `scanBasePackages`. AntPattern supported
- Changed behaviour of `Can't find package` inspection. Now it shows inspection till first unknown segment. AntPattern supported
- Added linemarker from property to library hint
- Fixed: property completion for class-reference provider from libraries
- Fixed: prefixFromUsage cache bug
- Fixed: AlreadyDisposedException
- Added: Generator for @PostConstruct methods
- Fixed: autowired fields in abstract class
- Fixed: esprito.spring.root.runConfiguration
- Fixed: Detect @Component bean for abstract class

### Spring AOP

- Added Spring AOP processing using Spring Boot Native

### Other

- Upgrade to intellij 242 branch
- Endpoints tool icon light

## 241.1.1834 - 2024-08-06

### Spring Core/Boot

- Fixed: Autocomplete in application.properties produces an error: NoSuchElementException: List is empty.
- Fixed: @ConfigurationProperties with lombok @Setter and Lombok plugin installed produces an error
- Added Inspection: `Should be kebab-case` for property key
- Fixed: Yaml property autocomplete inserts into previous line
- Fixed: kebab-case inspection description
- Fixed: Yaml PropertyLineMarker only for leaf elements
- Added beans search by name in `Search Everywhere`
- Performance: ConfigurationProperty prefix calculation was too slow
- Performance: Improves after performance tests on big projects
- Fixed: ConditionOnProperty is enabled even if it was disabled in properties
- Fixed @ConfigurationProperties - navigation/line markers

### Spring Data

- Fixed: support CoroutineCrudRepository
- Fixed: Repository injected through @Autowired and package enabled via @EnableJpaRespoitory
- Inspection: @EntityScan package support
- Fixed: Spring Data method name inspection - default interface methods were not analyzed

### Spring Web/MVC

- Updated: navigation between endpoint with template parameters and  `WebTestClient`, `MockMvcBuilders` methods
- Add navigation considering `WebTestClient.method` to endpoint. Add elements to endpoint's linemarker navigating to uri considering `WebTestClient.method`, `MockMvcBuilders.request`, `MockMvcBuilder.multipart`
- Add a gutter to the methods `RouterFunctions`: `coRouter`, `route`
- Fixed: navigation from endpoint's gutter
- Add `WebTestController` `expectBody[List]` methods autocompletion
- Add `RouterFunctions` `coRouter` methods autocompletion
- Add `RouterFunctions` `route` methods autocompletion
- Performance: endpoint usage search speed-up

### Other

- compatibility with internal 242 api 
- gradle kotlin module test problem
- Add error tracking via Sentry setup

## 241.1.1581 - 2024-06-10

### Spring Core/Boot

- Fixed: Inspection: Duplicate properties keys in different relaxed binding forms do not show error
- Find Usages: for property keys when used in different relaxed binding forms
- Fixed: Navigate to autowired candidates and bean declarations for wildcard type
- Fixed: Navigate to autowired candidates and bean declarations in Kotlin: arrays, collections and maps
- Make Spring `@Scheduled` description human-readable
- Inspection: property placeholder not in a kebab-case
- Fixed: Inspection "Cannot resolve key property" for non-kebab-case keys
- Fixed: Inspection "Autowire failed" for `ApplicationContext`
- Inspection: Kotlin `internal` modifier mangling
- The inspection text has been adjusted for `@ConfigurationProperties`
- Intention: create property description in `additional-metadata.json`
- Added reference from `DynamicPropertyRegistry.add` method to property
- Fixed inspection `resource name must begin with a slash`. Added valid prefixes
- Fixed `@Value` folding for Kotlin

### Spring Web/MVC

- Inspection: `WebController` `bodyToMono/Flux`, `awaitBody` type doesn't match endpoint
- Add `WebController` `bodyToMono/Flux`, `awaitBody` methods autocompletion
- Inspection: `WebController/WebTestController` uri parameters count
- Add Navigation from `WebClient/WebTestClient` to Controller endpoints

### Other

- Migrate Esprito to Explyt
- Update plugin description
- Fixed: Stale UAST cache

## 241.1.1303 - 2024-04-24

### Spring Core/Boot

- Added a gutter to the constructors of other classes that are used in the class with @ConfigurationProperties
- Added autocompletion in properties files for all classes fields
- Inspection `unresolved property key` supports Relaxed Binding
- Fixed inspection for `@Retention` on Spring annotations. Supported meta-annotations
- Fixed stackoverflow error while property calculation on some cases
- Support `@Scheduled` annotation

## 241.1.1263 - 2024-04-17

### Spring Core/Boot

- Fixed inspection for constructor parameters with default value: Class constructor properties annotated
  with `@ConfigurationProperties` must be nullable
- Property reference supports Relaxed Binding
- Auto-detection for Kotlin SpringBoot run configurations

### Other

- Added license check scheduler
- Fix: EDT exception in SpringToolRunConfigurationConfigurable

## 241.1.1199 - 2024-04-11

### Spring Core/Boot

- Inspection `unresolved property key` supports Relaxed Binding
- Fix: Kotlin constructor with default values counts as autowired
- Inspection: Warning: Spring @Value annotation string should start with "#{" "${" or resource prefixes

### Other

- License URL fix

## 241.1.1167 - 2024-04-09

### Spring Core/Boot

- LineMarker: Navigation from Kotlin constructor parameters to property declaration

### Spring Data

- Bean method doesn't navigate to autowired collection

### Other

- Upgrade to intellij 241 branch

## 2024.233.1151 - 2024-04-08

### Spring Data

- Spring Data methods name inspection (Repository: findAll property is unknown)
- Parse run configuration profile arguments
- LineMarker: Navigate to Bean Declaration for class/type injected through the @Bean annotation

### Spring Core/Boot

- Added inspection: Class constructor properties annotated with `@ConfigurationProperties` must be nullable
- Added `'ConditionalOn' bean filtering` setting with `true` as default value. On activation bean filtering works
  without auto-configurations
- Detect `context.register` as context root
- Support @SpringBootTest annotation
- LineMarker: Inactive bean
- Fix: reference publishEvent to inherited annotation listener
- Fix: inspection reference placeholder in yaml

### Spring Web/MVC

- Inspection for duplicated `@RequestMapping` endpoints

### Other

- Invalid name in Tools settings
- Added validate license panel

## 2024.233.1020 - 2024-03-22

### Spring Core/Boot

- Support `@ComponentScan` scope to find spring beans.
- Support `@Import` to find configurations.
- Inspection for methods annotated with `@Async`, `@Transactional`, `@Cacheable`, `@CachePut`, `@CacheEvict` work to prevent calls within the same class.
- Bean scope options in autocomplete, including custom scopes.
- Inspections for missing or problematic resource files in .properties and .yaml.
- Inspection for interfaces annotated with `@Cacheable`, `@CacheConfig`, `@CachePut`, `@CacheEvict`, `@Caching`: prohibit cache annotations on interfaces.
- Line marker navigates from `getBean` method to bean declaration.
- Fix: Remove or comment Bean class action does not recover (return back) bean gutter icon

### Spring Web/MVC

- Add Navigation from strings "redirect:" to controller endpoints.
- Enhanced MockMvc with better handling of multipart requests and parameter checks.
- Linemarkers for quick navigation to URLs defined in controller endpoints.
- Integrated OpenAPI spec navigation for both .yaml and .json formats.

### Spring Security

- Included reference checks for Spring beans within Spring Security annotations.

### Spring Data

- Detect JpaRepositories as beans.

### Other

- Switch to versioning 2024.{platformVersion}.{buildNumber}.
- Inspection for getResource method to ensure classpath resource path is correct.
- Inspections and tests to improve overall functionality.
- Automated Changelog introduced.
- Extended tests coverage for cases: bean inheritance, bean name navigation, bean as parameter.
- Added validate license panel in Settings/Tools/Esprito Spring Tools.
- Fix: Adjust inspection paths and keys.
- Fix: Set name Esprito Spring Tools in Settings/Tools.

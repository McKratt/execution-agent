package ch.poc.remediation;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.domain.properties.HasOwner;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.client.RestClient;

/** Dependency rules of the hexagonal architecture (mk-spring), plus the security rules of this server. */
@AnalyzeClasses(packages = "ch.poc.remediation", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String[] ORM_AND_JSON = {
            "jakarta.persistence..", "javax.persistence..", "org.hibernate..", "com.fasterxml.jackson..",
            "tools.jackson..", "jakarta.json..", "com.google.gson..", "org.json.."};

    private static final String CONFIGURATION = "ch.poc.remediation.configuration..";

    @ArchTest
    static final ArchRule domainAndApplicationHaveNoOrmOrJson = noClasses()
        .that().resideInAnyPackage("..domain..", "..application..")
        .should().dependOnClassesThat().resideInAnyPackage(ORM_AND_JSON);

    @ArchTest
    static final ArchRule domainIsFrameworkFreeAndSelfContained = noClasses()
        .that().resideInAPackage("..domain..")
        .should().dependOnClassesThat().resideInAnyPackage("..application..", "..adapter..", "org.springframework..");

    // Stricter than the skill: the application uses no Spring at all (no @Transactional or @PreAuthorize is needed:
    // there is no database, and the policy lives in the domain).
    @ArchTest
    static final ArchRule applicationUsesNoSpring = noClasses()
        .that().resideInAPackage("..application..")
        .should().dependOnClassesThat().resideInAPackage("org.springframework..");

    // The access token never enters the hexagon: no security, JWT or OAuth2 type, in the domain or the application.
    @ArchTest
    static final ArchRule theTokenNeverEntersTheHexagon = noClasses()
        .that().resideInAnyPackage("..domain..", "..application..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.security..", "com.nimbusds..",
                "io.modelcontextprotocol..", "org.springframework.ai..");

    @ArchTest
    static final ArchRule applicationDoesNotDependOnAdapters = noClasses()
        .that().resideInAPackage("..application..")
        .should().dependOnClassesThat().resideInAPackage("..adapter..");

    @ArchTest
    static final ArchRule adaptersHaveNoSpringStereotype = noClasses()
        .that().resideInAPackage("..adapter..")
        .and().areNotAnnotatedWith(Configuration.class)
        .and().areNotMetaAnnotatedWith(Controller.class)
        .should().beMetaAnnotatedWith(Component.class);

    @ArchTest
    static final ArchRule adaptersArePackagePrivate = classes()
        .that().resideInAPackage("..adapter..")
        .and().areTopLevelClasses()
        .should().notBePublic();

    @ArchTest
    static final ArchRule adaptersDoNotDependOnEachOther = slices()
        .matching("ch.poc.remediation.adapter.(*).(*)..")
        .should().notDependOnEachOther();

    @ArchTest
    static final ArchRule interfaceNamesFollowJavaConventions = noClasses()
        .that().areInterfaces()
        .should().haveSimpleNameEndingWith("Port")
        .orShould().haveSimpleNameEndingWith("UseCase")
        .orShould().haveSimpleNameEndingWith("Impl")
        .orShould().haveNameMatching(".*[.]I[A-Z][^.]*");

    @ArchTest
    static final ArchRule noImplSuffixOnClasses = noClasses().should().haveSimpleNameEndingWith("Impl");

    @ArchTest
    static final ArchRule nothingDependsOnConfiguration = noClasses()
        .that().resideOutsideOfPackage(CONFIGURATION)
        .should().dependOnClassesThat().resideInAPackage(CONFIGURATION);

    @ArchTest
    static final ArchRule nobodyDependsOnConfigurationClasses = noClasses()
        .should().dependOnClassesThat().areAnnotatedWith(Configuration.class);

    // Outgoing HTTP goes through RestClient built from the injected builder: no raw client, no static factory.
    // One exception: the configuration of the adapter names java.net.http.HttpClient to force HTTP/1.1 on the client that
    // Boot's builder creates (there is no property for it).
    private static final String HTTP_CLIENT_CONFIGURATION =
            "ch.poc.remediation.adapter.out.remediation.RemediationRestAdapterConfiguration";

    @ArchTest
    static final ArchRule noRawHttpClient = noClasses()
        .that().doNotHaveFullyQualifiedName(HTTP_CLIENT_CONFIGURATION)
        .should().dependOnClassesThat().resideInAnyPackage("java.net.http..", "org.apache.hc..", "okhttp3..")
        .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.HttpURLConnection");

    @ArchTest
    static final ArchRule theHttpClientConfigurationOnlyTouchesTheProtocolVersion = classes()
        .that().haveFullyQualifiedName(HTTP_CLIENT_CONFIGURATION)
        .should().onlyDependOnClassesThat(com.tngtech.archunit.base.DescribedPredicate.not(
                com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage("java.net.http.."))
            .or(com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf(java.net.http.HttpClient.class)));

    @ArchTest
    static final ArchRule restClientComesFromTheInjectedBuilder = noClasses()
        .should().callMethodWhere(JavaCall.Predicates.target(HasOwner.Predicates.With.owner(
                JavaClass.Predicates.equivalentTo(RestClient.class)))
            .and(JavaCall.Predicates.target(HasName.Predicates.nameMatching("create|builder"))));

    // The MCP tools get their identity from the security context, never from the protocol: this server's code does not
    // touch the SDK at all (io.modelcontextprotocol: transport context, exchange, request context, _meta of any
    // protocol revision), and from Spring AI's annotations it only uses @McpTool and @McpToolParam (not McpMeta,
    // McpProgressToken or the request contexts).
    @ArchTest
    static final ArchRule identityDoesNotComeFromTheMcpProtocol = noClasses()
        .should().dependOnClassesThat().resideInAPackage("io.modelcontextprotocol..")
        .orShould().dependOnClassesThat(JavaClass.Predicates.resideInAPackage("org.springframework.ai.mcp.annotation..")
            .and(com.tngtech.archunit.base.DescribedPredicate.not(JavaClass.Predicates.belongToAnyOf(McpTool.class,
                    org.springframework.ai.mcp.annotation.McpToolParam.class,
                    // the default values of @McpTool's own members, not something this server uses
                    org.springframework.ai.mcp.annotation.context.DefaultMetaProvider.class,
                    org.springframework.ai.mcp.annotation.context.MetaProvider.class))));

    @ArchTest
    static final ArchRule toolsLiveOnlyInTheMcpAdapter = methods()
        .that().areAnnotatedWith(McpTool.class)
        .should().beDeclaredInClassesThat().resideInAPackage("..adapter.in.mcp..");

    // No silent identity: no OAuth2 authorized-client machinery (cache, interceptor that may send an anonymous
    // request) and no client_credentials grant anywhere.
    @ArchTest
    static final ArchRule noAuthorizedClientMachinery = noClasses()
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.security.oauth2.client.web..")
        .orShould().dependOnClassesThat().haveFullyQualifiedName(
                "org.springframework.security.oauth2.client.OAuth2AuthorizedClient")
        .orShould().dependOnClassesThat().haveFullyQualifiedName(
                "org.springframework.security.oauth2.client.OAuth2AuthorizedClientService")
        .orShould().dependOnClassesThat().haveFullyQualifiedName(
                "org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager");

    @ArchTest
    static final ArchRule noClientCredentialsGrant = noClasses()
        .should().accessField(AuthorizationGrantType.class, "CLIENT_CREDENTIALS");

    // The token exchange stays inside its adapter.
    @ArchTest
    static final ArchRule oauth2ClientOnlyInTheTargetAdapter = noClasses()
        .that().resideOutsideOfPackage("ch.poc.remediation.adapter.out.remediation..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.security.oauth2.client..");

}

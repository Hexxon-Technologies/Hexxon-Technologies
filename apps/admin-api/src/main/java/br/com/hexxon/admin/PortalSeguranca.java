package br.com.hexxon.admin;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
class PortalSeguranca {
    @Bean
    @Order(1)
    SecurityFilterChain portal(HttpSecurity http, PortalCliente cliente, PasswordEncoder encoder,
                              org.springframework.jdbc.core.simple.JdbcClient db,
                              @Value("${hexxon.host:127.0.0.1}") String host) throws Exception {
        var provider = new DaoAuthenticationProvider(cliente::autenticar);
        provider.setPasswordEncoder(encoder);
        var repositorio = new HttpSessionSecurityContextRepository();
        repositorio.setSpringSecurityContextKey("HEXXON_PORTAL_CONTEXT");
        var csrf = new HttpSessionCsrfTokenRepository();
        csrf.setSessionAttributeName("HEXXON_PORTAL_CSRF");

        http.securityMatcher("/portal", "/portal/**", "/labs", "/labs/**")
            .authenticationManager(new ProviderManager(provider))
            .securityContext(c -> c.securityContextRepository(repositorio))
            .requestCache(c -> c.disable())
            .csrf(c -> c.csrfTokenRepository(csrf))
            .addFilterBefore(new Seguranca.Sessao(db, host), UsernamePasswordAuthenticationFilter.class)
            .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives(
                "default-src 'self'; img-src 'self' data:; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(DispatcherType.ERROR,DispatcherType.ASYNC).permitAll()
                .requestMatchers(HttpMethod.GET,"/labs","/labs/","/labs/temperatura","/labs/cobas","/labs/acessos","/labs/qualidade","/labs/reagentes","/labs/equipamentos","/labs/equipamentos/interfaceamento","/labs/equipamentos/manutencao","/labs/relatorios","/labs/auditoria","/labs/pendencias-cq","/labs/recepcao","/portal","/portal/","/portal/index.html",
                    "/portal/mira.js","/portal/mira.css","/portal/interfaceamento.js","/portal/interfaceamento.css","/portal/intelligence.js","/portal/labs.js","/portal/rotinas.js","/portal/estoque.js","/portal/manutencao.js","/portal/manutencao.css","/portal/temperatura.js","/portal/temperatura.css","/portal/relatorios.js","/portal/relatorios.css","/portal/recepcao.js","/portal/recepcao.css","/portal/institucional.js","/portal/triagem.js","/portal/assistencia.js","/portal/conversa.js","/portal/conversa.css","/portal/captura.js","/portal/assistencia.css","/portal/qualidade.js","/portal/cq-bio.js","/portal/cq-bio.css","/portal/portal.js","/portal/portal.css","/portal/biodiagnostico.svg","/portal/api/sessao").permitAll()
                .requestMatchers(HttpMethod.POST,"/portal/api/aceitar","/portal/api/recuperar").permitAll()
                .requestMatchers(HttpMethod.GET,"/portal/api/contextos/**","/portal/api/contextos").hasAuthority("CLIENTE")
                .requestMatchers(HttpMethod.POST,"/portal/api/contextos/*/produtos/labs/interfaceamento/**",
                    "/portal/api/contextos/*/institucional",
                    "/portal/api/contextos/*/senha","/portal/api/contextos/*/revogar-sessoes",
                    "/portal/api/contextos/*/produtos/labs/rotinas/*",
                    "/portal/api/contextos/*/produtos/labs/rotinas/reagentes/conciliar",
                    "/portal/api/contextos/*/produtos/labs/temperatura/*",
                    "/portal/api/contextos/*/produtos/labs/relatorios/*",
                    "/portal/api/contextos/*/produtos/labs/recepcao/*",
                    "/portal/api/contextos/*/produtos/labs/recepcao/marcacoes/*/anexos",
                    "/portal/api/contextos/*/produtos/labs/assistente/*",
                    "/portal/api/contextos/*/produtos/labs/assistente/*/stream",
                    "/portal/api/contextos/*/produtos/labs/cq/*","/portal/api/contextos/*/produtos/labs/pontos",
                    "/portal/api/contextos/*/produtos/labs/temperaturas").hasAuthority("CLIENTE")
                .anyRequest().denyAll())
            .formLogin(f -> f.loginPage("/portal/").loginProcessingUrl("/portal/api/login")
                .successHandler((req,res,auth) -> res.setStatus(204))
                .failureHandler((req,res,ex) -> Seguranca.erro(res,401,"Confira o e-mail, a senha e o vínculo.")))
            .logout(l -> l.logoutUrl("/portal/api/sair").invalidateHttpSession(false)
                .addLogoutHandler((req,res,auth) -> {
                    var sessao = req.getSession(false);
                    if (sessao!=null) sessao.removeAttribute("HEXXON_PORTAL_CONTEXT");
                }).logoutSuccessHandler((req,res,auth) -> res.setStatus(204)))
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req,res,ex) -> Seguranca.erro(res,401,"Entre no portal para continuar."))
                .accessDeniedHandler((req,res,ex) -> Seguranca.erro(res,403,"Acesso negado. Atualize a página.")));
        return http.build();
    }
}

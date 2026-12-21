package br.com.hexxon.admin;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Seguranca {
    static final class Conta extends User {
        final UUID id;
        final long versao;
        final String nome, perfil;
        Conta(UUID id, String email, String nome, String hash, String perfil, long versao, boolean ativa) {
            super(email,hash,ativa,true,true,true,List.of(new SimpleGrantedAuthority(perfil)));
            this.id=id;
            this.versao=versao;
            this.nome=nome;
            this.perfil=perfil;
        }
    }

    @Bean
    PasswordEncoder encoder() {
        return new Pbkdf2PasswordEncoder("",16,600_000,
            Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    }

    @Bean
    UserDetailsService contas(JdbcClient db) {
        return email -> db.sql("""
            SELECT id,email,nome,senha_hash,versao,
                CASE WHEN temporaria_ate IS NULL THEN perfil ELSE 'TROCA' END AS acesso,
                ativo AND (temporaria_ate IS NULL OR temporaria_ate>now()) AS habilitada
            FROM admin.operador WHERE email=?
            """).param(email.strip().toLowerCase(Locale.ROOT))
            .query((r,i) -> new Conta(r.getObject("id",UUID.class),r.getString("email"),r.getString("nome"),
                r.getString("senha_hash"),r.getString("acesso"),r.getLong("versao"),r.getBoolean("habilitada")))
            .optional().orElseThrow(() -> new UsernameNotFoundException("Acesso inválido"));
    }

    static void erro(HttpServletResponse res,int status,String texto) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write("{\"erro\":\""+texto+"\"}");
    }

    // Limite agregado por instância. Não guarda endereços, logins ou senhas tentados.
    static class Sessao extends OncePerRequestFilter {
        final JdbcClient db;
        private long inicio;
        private int tentativas;
        private final String host;
        Sessao(JdbcClient db, String host) {
            this.db=db;
            this.host=host;
        }

        boolean permite(HttpServletRequest req) {
            String recebido=req.getServerName();
            if ("127.0.0.1".equals(host)) return host.equals(recebido);
            if ("/pronto".equals(req.getRequestURI()) && "GET".equals(req.getMethod())
                    && "healthcheck.railway.app".equals(recebido)) return true;
            if (host.isBlank() || !host.equalsIgnoreCase(recebido)
                    || !"https".equalsIgnoreCase(req.getHeader("X-Forwarded-Proto"))) return false;
            String origem=req.getHeader("Origin");
            return origem==null || ("https://"+host).equalsIgnoreCase(origem);
        }

        private synchronized boolean permitir() {
            long agora=System.currentTimeMillis();
            if (agora-inicio>=60000) { inicio=agora; tentativas=0; }
            return ++tentativas<=20;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                throws IOException, ServletException {
            if (!permite(req)) {
                erro(res,403,"Use o endereço autorizado do painel.");
                return;
            }
            if (req.getMethod().equals("POST") && List.of("/api/login","/api/iniciar","/portal/api/login","/portal/api/aceitar","/portal/api/recuperar")
                    .contains(req.getServletPath()) && !permitir()) {
                erro(res,429,"Muitas tentativas. Aguarde um minuto.");
                return;
            }
            var auth=SecurityContextHolder.getContext().getAuthentication();
            if (auth!=null && auth.getPrincipal() instanceof Conta c && req.getServletPath().startsWith("/api/")) {
                boolean vigente=db.sql("""
                    SELECT EXISTS (SELECT FROM admin.operador WHERE id=? AND versao=? AND ativo
                        AND (temporaria_ate IS NULL OR temporaria_ate>now()))
                    """).params(c.id,c.versao).query(Boolean.class).single();
                if (!vigente) {
                    SecurityContextHolder.clearContext();
                    if (req.getSession(false)!=null) req.getSession(false).invalidate();
                    erro(res,401,"Acesso alterado. Entre novamente.");
                    return;
                }
            }
            if (auth!=null && auth.getPrincipal() instanceof PortalCliente.Conta pc && req.getServletPath().startsWith("/portal/api/")) {
                boolean vigente=db.sql("""
                    SELECT EXISTS (
                        SELECT FROM admin.conta_cliente c
                        JOIN admin.vinculo v ON v.pessoa_id=c.pessoa_id
                        LEFT JOIN admin.unidade u ON u.id=v.unidade_id
                        WHERE c.pessoa_id=? AND c.versao=? AND v.ativo AND v.convite='aceito'
                          AND v.portal_aceito_em IS NOT NULL AND (v.unidade_id IS NULL OR u.ativa)
                    )
                    """).params(pc.pessoa,pc.versao).query(Boolean.class).single();
                if (!vigente) {
                    SecurityContextHolder.clearContext();
                    var s=req.getSession(false);
                    if (s!=null) s.removeAttribute("HEXXON_PORTAL_CONTEXT");
                    if (!"/portal/api/sessao".equals(req.getServletPath())) {
                        erro(res,401,"Acesso alterado. Entre novamente.");
                        return;
                    }
                }
            }
            chain.doFilter(req,res);
        }
    }

    @Bean
    @Order(0)
    SecurityFilterChain webhookWhatsapp(HttpSecurity http,JdbcClient db,
                                        @Value("${hexxon.host:127.0.0.1}") String host) throws Exception {
        http.securityMatcher("/webhooks/whatsapp", "/api/coletor/**")
            .csrf(c -> c.disable())
            .requestCache(c -> c.disable())
            .addFilterBefore(new Sessao(db, host),UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.GET,"/webhooks/whatsapp").permitAll()
                .requestMatchers(HttpMethod.POST,"/webhooks/whatsapp","/api/coletor/**").permitAll()
                .anyRequest().denyAll());
        return http.build();
    }

    @Bean
    @Order(0)
    SecurityFilterChain interfaceamentoEstacao(HttpSecurity http,JdbcClient db,
                                               @Value("${hexxon.host:127.0.0.1}") String host) throws Exception {
        http.securityMatcher("/api/interfaceamento/v1/**")
            .csrf(c -> c.disable())
            .requestCache(c -> c.disable())
            .addFilterBefore(new Sessao(db, host),UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.POST,"/api/interfaceamento/v1/heartbeat","/api/interfaceamento/v1/eventos").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/interfaceamento/v1/eventos/*/recibo").permitAll()
                .anyRequest().denyAll());
        return http.build();
    }

    @Bean
    SecurityFilterChain painel(HttpSecurity http,JdbcClient db,Equipe equipe,
                                @Value("${hexxon.host:127.0.0.1}") String host) throws Exception {
        http.requestCache(c -> c.disable())
            .addFilterBefore(new Sessao(db, host),UsernamePasswordAuthenticationFilter.class)
            .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives(
                "default-src 'self'; img-src 'self' data:; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET,"/pronto","/","/index.html","/intelligence.js","/intelligence.css","/painel.css","/hexxon.css","/hx-page.js","/executivo.js","/painel.js","/acesso.js",
                                 "/centrais.js","/centrais.css","/organizacao.js","/inter-tight.ttf","/api/sessao").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/iniciar").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/senha").authenticated()
                .requestMatchers(HttpMethod.GET,"/api/resumo","/api/executivo","/api/empresas/*","/api/empresas/*/institucional").hasAnyAuthority("ADMIN","COMERCIAL","CONSULTA")
                .requestMatchers(HttpMethod.PUT,"/api/executivo/preferencias").hasAuthority("ADMIN")
                .requestMatchers(HttpMethod.POST,"/api/executivo/leituras").hasAnyAuthority("ADMIN","COMERCIAL","CONSULTA")
                .requestMatchers(HttpMethod.POST,"/api/empresas","/api/empresas/**").hasAnyAuthority("ADMIN","COMERCIAL")
                .requestMatchers(HttpMethod.PUT,"/api/empresas/**").hasAnyAuthority("ADMIN","COMERCIAL")
                .requestMatchers("/api/intelligence","/api/intelligence/**","/api/usuarios","/api/usuarios/**","/api/historico","/api/empresas/*/auditoria").hasAuthority("ADMIN")
                .anyRequest().denyAll())
            .formLogin(f -> f.loginPage("/").loginProcessingUrl("/api/login")
                .successHandler((req,res,auth) -> {
                    var c=(Conta)auth.getPrincipal();
                    equipe.registrar(c.id,c.id,"Entrou no painel");
                    res.setStatus(204);
                })
                .failureHandler((req,res,ex) -> erro(res,401,"Confira o e-mail, a senha e a situação da conta.")))
            .logout(l -> l.logoutUrl("/api/sair").logoutSuccessHandler((req,res,auth) -> res.setStatus(204)))
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req,res,ex) -> erro(res,401,"Entre para continuar."))
                .accessDeniedHandler((req,res,ex) -> erro(res,403,"Acesso negado. Confira o perfil ou atualize a página.")));
        return http.build();
    }
}

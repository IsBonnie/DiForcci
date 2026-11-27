package com.isadiforcci.auth.config;

import com.isadiforcci.auth.service.UsuarioDetailsService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
public class SecurityConfig {

    public static final String MENSAGEM_SESSAO_EXPIRADA =
            "Sua sessão expirou. Entre novamente para continuar.";

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(
            UsuarioDetailsService usuarioDetailsService,
            PasswordEncoder passwordEncoder) {

        DaoAuthenticationProvider provider =
                new DaoAuthenticationProvider();

        provider.setUserDetailsService(usuarioDetailsService);
        provider.setPasswordEncoder(passwordEncoder);

        return provider;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            DaoAuthenticationProvider authenticationProvider
    ) throws Exception {

        LoginUrlAuthenticationEntryPoint loginEntryPoint =
                new LoginUrlAuthenticationEntryPoint("/login.html");

        http
            .authenticationProvider(authenticationProvider)

            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                    "/",
                    "/index.html",
                    "/contact.html",
                    "/orçamento.html",
                    "/planejamento.html",
                    "/assets/**",
                    "/css/**",
                    "/js/**",
                    "/images/**",
                    "/login.html",
                    "/csrf",
                    "/favicon.ico",
                    "/img/**"
                ).permitAll()
                .anyRequest().hasRole("ADMIN")
            )

            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) -> {
                    if (isRequisicaoApiAdministrativa(request)) {
                        escreverRespostaJsonErro(
                                response,
                                HttpServletResponse.SC_UNAUTHORIZED,
                                MENSAGEM_SESSAO_EXPIRADA
                        );
                    } else {
                        loginEntryPoint.commence(request, response, authException);
                    }
                })
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    if (isRequisicaoApiAdministrativa(request)) {
                        String mensagem = (accessDeniedException instanceof CsrfException)
                                ? "Token de segurança (CSRF) ausente ou inválido. Recarregue a página e tente novamente."
                                : "Acesso negado. Permissão administrativa obrigatória.";
                        escreverRespostaJsonErro(
                                response,
                                HttpServletResponse.SC_FORBIDDEN,
                                mensagem
                        );
                    } else {
                        response.sendError(HttpServletResponse.SC_FORBIDDEN, "Acesso negado.");
                    }
                })
            )

            .formLogin(form -> form
                .loginPage("/login.html")
                .loginProcessingUrl("/login")
                .defaultSuccessUrl("/admin.html", true)
                .failureUrl("/login.html?error")
                .permitAll()
            )

            .logout(logout -> logout
                .logoutSuccessUrl("/login.html?logout")
                .permitAll()
            );

        return http.build();
    }

    public static boolean isRequisicaoApiAdministrativa(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            String uri = request.getRequestURI();
            String ctx = request.getContextPath();
            if (uri != null) {
                path = (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx))
                        ? uri.substring(ctx.length())
                        : uri;
            }
        }
        if (path == null) {
            return false;
        }
        return path.equals("/remessas") || path.startsWith("/remessas/")
                || path.equals("/produtos") || path.startsWith("/produtos/")
                || path.equals("/estoque") || path.startsWith("/estoque/");
    }

    private static void escreverRespostaJsonErro(
            HttpServletResponse response,
            int statusHttp,
            String mensagem) throws IOException {

        response.setStatus(statusHttp);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String msgSegura = mensagem != null ? mensagem.replace("\"", "\\\"") : "Erro de autenticação.";
        String json = "{\"erro\":\"" + msgSegura + "\",\"message\":\"" + msgSegura + "\"}";
        response.getWriter().write(json);
        response.getWriter().flush();
    }
}

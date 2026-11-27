package com.isadiforcci.remessa.controller;

import com.isadiforcci.remessa.dto.ConferirEntradaRemessaDTO;
import com.isadiforcci.remessa.dto.ResolverDivergenciaUnidadeDTO;
import com.isadiforcci.remessa.dto.SalvarRemessaDTO;
import com.isadiforcci.remessa.service.RemessaService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/remessas")
public class RemessaController {

    private final RemessaService remessaService;

    public RemessaController(RemessaService remessaService) {
        this.remessaService = remessaService;
    }

    @GetMapping
    public List<Map<String, Object>> listarRemessas() {
        return remessaService.listarRemessas();
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> buscarPorId(@PathVariable Long id) {
        Map<String, Object> remessa = remessaService.buscarPorIdComItens(id);
        if (remessa == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("erro", "Remessa não encontrada."));
        }
        return ResponseEntity.ok(remessa);
    }

    @PostMapping
    public ResponseEntity<?> salvarRemessa(
            @RequestBody(required = false) SalvarRemessaDTO dto,
            HttpServletRequest request) {

        HttpSession session = request != null ? request.getSession(false) : null;
        String sessionId = session != null ? session.getId() : null;

        Map<String, Object> resultado = remessaService.salvarRemessa(dto, sessionId);
        return ResponseEntity.status(HttpStatus.CREATED).body(resultado);
    }

    @PostMapping("/previa/{previaId}/itens/{ordem}/resolucao-unidade")
    public ResponseEntity<?> resolverDivergenciaUnidade(
            @PathVariable String previaId,
            @PathVariable int ordem,
            @RequestBody(required = false) ResolverDivergenciaUnidadeDTO dto,
            HttpServletRequest request,
            Principal principal) {

        HttpSession session = request != null ? request.getSession(false) : null;
        String sessionId = session != null ? session.getId() : null;
        String usuarioAutenticado = extrairUsuarioAutenticado(principal);

        Map<String, Object> resultado = remessaService.resolverDivergenciaUnidadePrevia(
                previaId,
                ordem,
                dto,
                sessionId,
                usuarioAutenticado
        );
        return ResponseEntity.ok(resultado);
    }

    @DeleteMapping("/previa/{previaId}/itens/{ordem}/resolucao-unidade")
    public ResponseEntity<?> cancelarResolucaoDivergenciaUnidade(
            @PathVariable String previaId,
            @PathVariable int ordem,
            HttpServletRequest request) {

        HttpSession session = request != null ? request.getSession(false) : null;
        String sessionId = session != null ? session.getId() : null;

        Map<String, Object> resultado = remessaService.cancelarResolucaoDivergenciaUnidadePrevia(
                previaId,
                ordem,
                sessionId
        );
        return ResponseEntity.ok(resultado);
    }

    @PostMapping("/{id}/conferir-entrada")
    public ResponseEntity<?> conferirEntradaRemessa(
            @PathVariable Long id,
            @RequestBody(required = false) ConferirEntradaRemessaDTO dto,
            Principal principal) {

        String usuarioAutenticado = extrairUsuarioAutenticado(principal);
        Map<String, Object> resultado = remessaService.conferirEntradaRemessa(id, dto, usuarioAutenticado);
        return ResponseEntity.ok(resultado);
    }

    private String extrairUsuarioAutenticado(Principal principal) {
        if (principal != null && principal.getName() != null && !principal.getName().isBlank()) {
            return principal.getName().trim();
        }
        Authentication auth = SecurityContextHolder.getContext() != null
                ? SecurityContextHolder.getContext().getAuthentication()
                : null;
        if (auth != null && auth.isAuthenticated() && auth.getName() != null && !auth.getName().isBlank()
                && !"anonymousUser".equalsIgnoreCase(auth.getName())) {
            return auth.getName().trim();
        }
        return null;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> tratarErroStatus(ResponseStatusException erro) {
        String mensagem = erro.getReason() != null
                ? erro.getReason()
                : "Erro ao processar a operação da remessa.";
        return ResponseEntity.status(erro.getStatusCode())
                .body(Map.of("erro", mensagem, "message", mensagem));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> tratarJsonInvalido(HttpMessageNotReadableException erro) {
        String mensagem = "Os dados enviados possuem formato JSON inválido.";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("erro", mensagem, "message", mensagem));
    }
}

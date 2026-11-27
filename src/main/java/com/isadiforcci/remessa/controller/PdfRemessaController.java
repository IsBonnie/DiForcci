
package com.isadiforcci.remessa.controller;

import com.isadiforcci.remessa.dto.PreviaItemRemessaDTO;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService;
import com.isadiforcci.remessa.service.InterpretadorRemessaService;
import com.isadiforcci.remessa.service.PdfRemessaService;
import com.isadiforcci.remessa.service.PreviaRemessaService;

import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/remessas/pdf")
public class PdfRemessaController {

    private final PdfRemessaService pdfService;
    private final InterpretadorRemessaService interpretador;
    private final PreviaRemessaService previaRemessaService;
    private final GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService;

    public PdfRemessaController(
            PdfRemessaService pdfService,
            InterpretadorRemessaService interpretador,
            PreviaRemessaService previaRemessaService) {
        this(pdfService, interpretador, previaRemessaService, null);
    }

    @Autowired
    public PdfRemessaController(
            PdfRemessaService pdfService,
            InterpretadorRemessaService interpretador,
            PreviaRemessaService previaRemessaService,
            GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService) {

        this.pdfService = pdfService;
        this.interpretador = interpretador;
        this.previaRemessaService = previaRemessaService;
        this.gerenciadorPreviaAutenticadaService = gerenciadorPreviaAutenticadaService;
    }

    @PostMapping(
        value = "/ler",
        consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<?> lerPdf(
            @RequestParam("arquivo") MultipartFile arquivo) {

        try {
            String texto = pdfService.extrairTexto(arquivo);

            return ResponseEntity.ok(Map.of(
                "texto", texto,
                "codigosEncontrados",
                interpretador.extrairCodigos(texto),
                "itensEncontrados",
                interpretador.extrairItens(texto)
            ));

        } catch (IllegalArgumentException erro) {
            return ResponseEntity.badRequest()
                .body(Map.of("erro", erro.getMessage()));

        } catch (IOException erro) {
            return ResponseEntity.badRequest()
                .body(Map.of("erro", "Não foi possível ler o PDF."));
        }
    }

    @PostMapping(
        value = "/previa",
        consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<?> previaPdf(
            @RequestParam("arquivo") MultipartFile arquivo,
            HttpSession session) {

        try {
            String sessionId = session != null ? session.getId() : null;
            if (session != null && gerenciadorPreviaAutenticadaService != null) {
                session.setAttribute(
                        GerenciadorPreviaAutenticadaService.ATRIBUTO_SESSAO_GUARD,
                        gerenciadorPreviaAutenticadaService.criarSessionGuard(sessionId)
                );
            }

            List<PreviaItemRemessaDTO> itensPrevia = previaRemessaService.gerarPrevia(arquivo, sessionId);

            ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
            if (!itensPrevia.isEmpty() && itensPrevia.get(0).getPreviaId() != null) {
                builder.header("X-Previa-Id", itensPrevia.get(0).getPreviaId());
            }
            return builder.body(itensPrevia);

        } catch (IllegalArgumentException erro) {
            return ResponseEntity.badRequest()
                .body(Map.of("erro", erro.getMessage()));

        } catch (IOException erro) {
            return ResponseEntity.badRequest()
                .body(Map.of("erro", "Não foi possível ler o PDF."));
        }
    }
}

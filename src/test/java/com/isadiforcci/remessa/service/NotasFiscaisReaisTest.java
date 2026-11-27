package com.isadiforcci.remessa.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class NotasFiscaisReaisTest {

    // PDFs externos: não publica notas fiscais no repositório. Para executar:
    // mvn "-Dnotas.pdf.dir=C:/caminho/REMESSAS" test
    private static final Map<String, String> ESPERADOS = Map.of(
            "0058334", "5 KG 1222.400;16 UN 96.000;7845 UN 288.000",
            "56771", "5 KG 5874.300;9 KG 42.000;12 KG 1000.000;15 UN 100.000;16 UN 120.000;"
                    + "18 KG 21.092;19 KG 10.946;35 UN 210.000;36 UN 36.000;5055 KG 10.000;"
                    + "5076 KG 50.000;5080 UN 96.000;7845 UN 156.000",
            "57222", "5 KG 6136.200;11 KG 1100.000;12 KG 1200.000;13 UN 840.000;15 UN 100.000;"
                    + "16 UN 60.000;35 UN 126.000;36 UN 54.000;39 UN 1104.000;5080 UN 96.000;7845 UN 288.000",
            "57690", "5 KG 4135.500;11 KG 300.000;12 KG 1100.000;13 UN 504.000;15 UN 50.000;"
                    + "24 KG 19.568;32 UN 504.000;36 UN 540.000;39 UN 2160.000;5055 KG 20.000;"
                    + "5076 KG 25.000;5080 UN 360.000;7845 UN 252.000"
    );

    @ParameterizedTest(name = "NF {0}: todos os códigos, unidades e quantidades")
    @ValueSource(strings = {"0058334", "56771", "57222", "57690"})
    void validaNotaReal(String numero) throws Exception {
        String diretorio = System.getProperty("notas.pdf.dir");
        assertNotNull(diretorio, "Configure -Dnotas.pdf.dir para apontar para as notas reais.");
        Path pdf = Path.of(diretorio, numero + ".pdf");
        assertTrue(Files.isRegularFile(pdf),
                "PDF necessário: " + pdf + ". Configure -Dnotas.pdf.dir para apontar para as notas reais.");
        MockMultipartFile arquivo = new MockMultipartFile(
                "arquivo", numero + ".pdf", "application/pdf", Files.readAllBytes(pdf));
        String texto = new PdfRemessaService().extrairTexto(arquivo);
        InterpretadorRemessaServiceTest.assertItens(new InterpretadorRemessaService(), texto, ESPERADOS.get(numero));
    }
}

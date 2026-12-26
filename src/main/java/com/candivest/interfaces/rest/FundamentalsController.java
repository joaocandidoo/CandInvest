package com.candivest.interfaces.rest;

import com.candivest.application.PdfFundamentalsService;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.PdfAnalysisResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/api/fundamentals")
public class FundamentalsController {

    private final PdfFundamentalsService pdfService;

    public FundamentalsController(PdfFundamentalsService pdfService) {
        this.pdfService = pdfService;
    }

    @PostMapping("/extract-pdf")
    public ResponseEntity<?> extractPdf(@RequestParam("file") MultipartFile file) {
        try {
            if (file.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("message", "Envie um arquivo PDF valido."));
            }
            PdfAnalysisResponse analysis = pdfService.analyzePdf(file.getBytes(), file.getOriginalFilename());
            return ResponseEntity.ok(analysis);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", "Falha ao analisar PDF: " + e.getMessage()));
        }
    }

    @PostMapping("/confirm")
    public ResponseEntity<?> confirmAndSave(@RequestBody PdfFundamentalsService.ConfirmPdfRequest request) {
        try {
            AssetFundamentals saved = pdfService.confirmAndSave(request);
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "ticker", saved.ticker(),
                    "message", "Fundamentos e auditoria de Red Flags de " + saved.ticker() + " confirmados e salvos no SQLite."
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }
}

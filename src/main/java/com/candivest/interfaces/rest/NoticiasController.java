package com.candivest.interfaces.rest;

import com.candivest.application.NoticiasService;
import com.candivest.domain.model.NoticiasResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class NoticiasController {

    private final NoticiasService noticiasService;

    public NoticiasController(NoticiasService noticiasService) {
        this.noticiasService = noticiasService;
    }

    @GetMapping("/noticias/mercado")
    public ResponseEntity<NoticiasResponse> getNoticiasMercado(
            @RequestParam(defaultValue = "false") boolean forcar
    ) {
        return ResponseEntity.ok(noticiasService.obterNoticiasMercado(forcar));
    }

    @GetMapping("/ativos/{ticker}/noticias")
    public ResponseEntity<NoticiasResponse> getNoticiasAtivo(
            @PathVariable String ticker,
            @RequestParam(defaultValue = "false") boolean forcar
    ) {
        return ResponseEntity.ok(noticiasService.obterNoticiasAtivo(ticker, forcar));
    }
}

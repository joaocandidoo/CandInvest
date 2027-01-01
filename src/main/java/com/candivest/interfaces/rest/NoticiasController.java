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

    @GetMapping({"/news", "/noticias"})
    public ResponseEntity<NoticiasResponse> getNews(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String ticker,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String category,
            @RequestParam(required = false, defaultValue = "TODOS") String period,
            @RequestParam(required = false) String date,
            @RequestParam(defaultValue = "false") boolean forcar,
            @RequestParam(defaultValue = "20") int limit
    ) {
        String effectiveScope = (scope != null && !scope.isBlank()) ? scope : category;
        NoticiasService.NewsFilter filter = NoticiasService.NewsFilter.of(
                q, ticker, effectiveScope, period, date, forcar, limit
        );
        return ResponseEntity.ok(noticiasService.buscarNoticias(filter));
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

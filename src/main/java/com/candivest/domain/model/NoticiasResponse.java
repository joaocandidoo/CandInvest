package com.candivest.domain.model;

import java.util.List;

public record NoticiasResponse(
        String chave,
        String atualizadaEm,
        boolean doCache,
        List<NoticiaItem> noticias
) {
}

package com.candivest.domain.model;

public record NoticiaItem(
        String chave,
        String titulo,
        String fonte,
        String url,
        String resumo,
        String publicadoEm,
        String coletadoEm
) {
}

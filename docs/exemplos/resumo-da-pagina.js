(() => ({
    titulo: document.title,
    idioma: document.documentElement.lang,
    links: document.links.length,
    imagens: document.images.length,
    imagensSemTextoAlternativo: document.querySelectorAll('img:not([alt])').length,
    largura: innerWidth,
    altura: innerHeight
}))()

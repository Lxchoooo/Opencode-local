Implementação experimental de visão de tela para Android 13 ou superior. A validação em aparelho permanece pendente.

- Leitura de hierarquia por Accessibility, captura autorizada por MediaProjection e OCR latino local com ML Kit.
- Modos automático, captura única, contínuo, região, somente texto e detalhado. Leitura de imagens exige autorização separada e suporte confirmado do modelo.
- Ferramentas screen_read, screen_image e screen_highlight vinculadas pelo motor à sessão de origem.
- Janela flutuante com quatro tamanhos, arraste, redimensionamento e transparência, usando a mesma conversa e o mesmo motor.
- Comparação de pixels antes do OCR e histórico opcional de até quatro capturas na memória, apagado ao parar.

Passaram cinco testes Kotlin e 18 testes Bun. O ambiente não permitiu iniciar o emulador e não possui aparelho conectado. Captura real, OCR em terminais e navegadores, rotação, teclado na janela, streaming, inferência multimodal e consumo de RAM, CPU e bateria seguem sem validação em dispositivo. Os limites e o funcionamento estão documentados em docs/SCREEN_VISION.md.

Privacidade — as capturas locais ficam na memória. Ao autorizar o envio ao modelo, as imagens entregues pela ferramenta podem integrar o histórico persistente da conversa e a retenção do provedor. Parar a captura apaga a memória local da visão, preservando o histórico já enviado.

Mantém a assinatura e o pacote da prévia 0.8.6. O recurso é ativado pelo botão de olho da conversa ou em Configurações locais → Arquivos → Visão de tela.

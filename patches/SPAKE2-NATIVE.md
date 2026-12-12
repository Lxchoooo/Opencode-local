O port Java e o port C de SPAKE2 foram apenas investigados. A implementação Java falhou no teste de troca; o port C usava rand() para gerar material efêmero. Nenhum desses algoritmos é usado no APK entregue.

A ponte em standalone/native/spake/jni.cpp e as duas classes de compatibilidade foram escritas para delegar ao SPAKE2 oficial de AOSP BoringSSL android-13.0.0_r1, commit 8e53732cc1f8491dd242e52048bcf40d162e43a0. Não há alteração do algoritmo; RAND_bytes usa o gerador criptográfico da biblioteca. A biblioteca é compilada para host de testes, Android ARM64 e Android x86_64. Símbolos da biblioteca estática ficam ocultos, evitando colisão com Conscrypt.

A ponte valida estado/tamanho, não imprime diagnósticos e destrói cada contexto uma única vez. O teste compara as chaves calculadas pelos dois participantes e verifica ausência de stdout e destruição idempotente. O teste instrumentado verifica também a biblioteca empacotada. O pareamento TLS com adbd real permanece pendente.

# Image Recovery para Android

A versão 5.0 beta 01 é um aplicativo nativo separado da versão web 4.1. Não precisa de conexão nem de conta. Use Android 10 ou mais recente em ARM64. Reserve espaço para o APK, a instalação, cerca de 100 MB de modelos extraídos no primeiro uso e as fotos exportadas.

## Primeiro retrato

1. Toque em **Escolher fotografia**. Prefira um arquivo local na resolução original.
2. Confira **Rostos**. A marca verde ativa o processamento facial, a laranja o desativa. Toque para alternar. Pressione uma região sem marca para incluir um rosto ou pressione uma marca manual para removê-la.
3. Toque em **Recuperar fotografia**. Na primeira execução o app copia os modelos para seu armazenamento privado. Mantenha a tela aberta.
4. Use **Ampliar** e **Original** para inspecionar o mesmo recorte. Compare olhos, dentes, cabelo e contorno do rosto. Se um rosto parecer diferente, reduza a nitidez ou ative **Manter rostos intactos** e processe novamente.
5. **Salvar PNG na galeria** cria uma cópia em Pictures/Image Recovery. A imagem original permanece no lugar.

A seleção de rostos controla o reforço neural e a proteção facial. A segmentação de pessoas atua separadamente sobre pele, roupas e fundo. Para conservar os pixels centrais de um rosto mantenha sua marca ativa e ligue a proteção. A proteção se refere à base decodificada. O app trabalha em sRGB e limita a base a 13 MP, 6.000 pixels por lado ou menos conforme a memória do processo. A tela indica quando houve redução. O PNG não inclui os metadados originais.

## Funcionamento

- YuNet localiza os rostos. PP-HumanSeg separa pessoas do fundo e repete a análise em recortes menores de fotos de grupo.
- O desfoque usa a máscara como peso para reduzir o vazamento de cor. Não estima distância real. Pode errar em cabelos, multidões e objetos parcialmente encobertos.
- A correção de pele procura iluminação magenta. Ajuste o controle para zero se as cores já estiverem boas.
- NAFNet do OpenCV Zoo usa pooling global de canais adaptado aos recortes de 192 × 192. O grafo original com somas cumulativas falha em recortes pequenos. Os pesos são mantidos.
- O Real-ESRGAN general x4v3 convertido para ONNX trabalha com recortes de 144 × 144 e gera 576 × 576. A saída recupera parte do contraste por meio de diferenças limitadas de luminância. O arquivo final permanece na resolução de trabalho. Os modelos podem estimar detalhes imprecisos.
- Cada modelo é executado por vez na CPU com ONNX Runtime 1.22.0. Sem permissão de internet. O app não envia fotos, não cadastra identidades e não contém chaves de API. A galeria do sistema pode ter sincronização própria.

## Compilação reproduzível a partir dos fontes

Em Linux x86-64, instale Java 21 com keytool, Python 3.11 ou 3.12 com venv, curl, unzip, zip e openssl. Revise os termos do SDK Android e as licenças dos fornecedores antes de usar e redistribuir. O primeiro preparo requer internet. Os endereços e resumos SHA-256 ficam em tools.list e checksums. Se um arquivo mudar, revise a origem antes de atualizar o resumo.

```sh
cd android
bash setup.sh
bash build.sh
bash verify.sh
```

Para o emulador, use `ARCHS=x86_64 bash build.sh teste.apk`. A primeira compilação cria uma chave privada em private/. Guarde-a fora do Git. Builds assinados com chaves diferentes não podem substituir uma instalação existente.

Para o teste de integração local, use `bash runTest /caminho/retrato.png` com um PNG ou JPEG de teste com pelo menos um rosto visível. O teste de desktop salva uma cópia terminada em .test.png ao lado da entrada. Use imagens de até 3 MP no teste de desktop ou amplie o heap da JVM. Ele verifica a execução dos modelos, a proteção central e a saída neutra. As imagens de teste não integram o projeto.

Os arquivos de licença dos fornecedores ficam no APK. Os pesos e as chaves de assinatura ficam fora do repositório. A versão web continua em ../index.html.

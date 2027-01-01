# Histórico

## Não lançado

- Inventário rejeita entradas internas com caminhos ambíguos, metadados de arquivos especiais, criptografia ou diretórios com conteúdo antes da descompressão.

- Resumo opcional do inventário de distribuição em JSON agregado, sem nomes ou hashes, preservando as validações e sem executar o JAR.

- Inventário local limita arquivos JAR e expansão cumulativa de dependências, recusa links simbólicos e arquivos especiais, e calcula SHA-256 sobre os bytes efetivamente inspecionados.
- Smoke local recusa JAR alterado desde o inventário e executa cópia temporária dos bytes verificados.

- Rejeita notações de paginação ambíguas antes da consulta, incluindo hexadecimal, sinais e espaços.

- Consultas paginadas e resumos rejeitam parâmetros desconhecidos ou não suportados com HTTP 400, antes de consultar o banco; padrões só quando omitidos.

- Consulta agregada da capacidade do catálogo local por titular, sem dados individuais ou valores monetários.

- Resumo agregado de todas as moedas por titular e status opcional, sem combinar moedas distintas.

## 0.2.0

- Listagem e resumo rejeitam filtros escalares vazios, repetidos e aliases de array; paginação padrão apenas na omissão.

- Candidato local: limite configurável por titular ou catálogo compartilhado (até 10.000), HTTP 507 para novas entradas quando cheio, sem remover registros; replay e conflito permanecem anteriores à verificação de capacidade.

- Modo local opcional por titular: separação de registros, consultas, resumos e idempotência; preservado o modo compartilhado original.
- Recibos opacos numéricos no modo por titular, sem expor a sequência interna compartilhada; DTO explícito, consultas filtradas e regressões HTTP reais de concorrência/acesso cruzado.
- Auditoria local diferencia o status observado de falhas propagadas; smoke do JAR valida os dois modos separadamente com dados fictícios e ausência de segredos nos logs.
- A sessão H2 permanece volátil, sem migração de bancos antigos ou suporte à operação financeira real.

## 0.1.1

- Tomcat embarcado alinhado na versão 11.0.30, conforme [avisos oficiais de segurança](https://tomcat.apache.org/security-11.html), que incluem correções para versões até 11.0.29. A distribuição verifica as três bibliotecas efetivamente incorporadas.
- SnakeYAML atualizado para 2.7 ([histórico oficial](https://github.com/snakeyaml/snakeyaml/blob/master/src/changes/changes.xml), mudança #1115; [Maven Central](https://central.sonatype.com/artifact/org.yaml/snakeyaml/versions)). O inventário recusa versões antigas e misturadas.
- Preservados os limites loopback, o escopo demonstrativo e o smoke HTTP.

## 0.1.0

- Criação idempotente opcional local com validação, replay e conflito.
- Candidato JAR executável versionado com timestamp fixo e licença MIT.
- Inventário de dependências efetivamente incorporadas, hashes e avisos.
- Smoke de autorização e transições via HTTP loopback; sem pagamento real.

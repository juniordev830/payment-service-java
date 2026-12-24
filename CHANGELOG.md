# Histórico

## 0.1.1

- Tomcat embarcado alinhado na versão 11.0.30, conforme [avisos oficiais de segurança](https://tomcat.apache.org/security-11.html), que incluem correções para versões até 11.0.29. A distribuição verifica as três bibliotecas efetivamente incorporadas.
- SnakeYAML atualizado para 2.7 ([histórico oficial](https://github.com/snakeyaml/snakeyaml/blob/master/src/changes/changes.xml), mudança #1115; [Maven Central](https://central.sonatype.com/artifact/org.yaml/snakeyaml/versions)). O inventário recusa versões antigas e misturadas.
- Preservados os limites loopback, o escopo demonstrativo e o smoke HTTP.

## 0.1.0

- Criação idempotente opcional local com validação, replay e conflito.
- Candidato JAR executável versionado com timestamp fixo e licença MIT.
- Inventário de dependências efetivamente incorporadas, hashes e avisos.
- Smoke de autorização e transições via HTTP loopback; sem pagamento real.

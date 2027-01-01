# Candidato de distribuição local 0.2.0

Este é um simulador educacional de registros e decisões de pagamento, sem
processamento bancário, integração de adquirentes, dados reais ou publicação
em produção. A versão não é uma certificação comercial.

## Construção e testes

Com Java 17, Python 3 e acesso ao Maven na primeira compilação:

```sh
bash ./mvnw --batch-mode test
python3 -m unittest discover -s tests -v
bash ./mvnw --batch-mode clean package -DskipTests
python3 scripts/distribution.py target/microsservico-pagamentos-0.2.0.jar --smoke
```

O CI compila o mesmo código duas vezes com timestamp fixo e compara os JARs;
a reproducibilidade é definida dentro da mesma versão de JDK, Maven e
dependências. O teste inicia o executável em diretório temporário, usa
tokens gerados somente para o teste e dados fictícios, inicia separadamente os modos compartilhado e por titular, valida isolamento, recibos opacos, replay, capacidade reduzida a um registro por titular (507 para novas entradas sem afetar replay) e não exposição de credenciais/digests/chaves nos logs, não consulta redes
externas e finaliza o processo. Após três aquecimentos, mede 20 chamadas HTTP sequenciais do resumo de um registro em cada modo (mediana, p95 e máximo): não é teste de carga nem prova de desempenho de produção. O relatório JSON inventaria os JARs realmente
incorporados, hashes e caminhos de avisos encontrados dentro deles. A licença
MIT do código é incluída no pacote. Componentes sem licença incorporada são
explicitamente listados: consulte os termos oficiais das versões indicadas
antes de redistribuir. O inventário não é parecer jurídico nem auditoria de
vulnerabilidades; nenhuma venda ou distribuição externa foi autorizada.

O inventário aceita apenas arquivos regulares, com limite de 128 MiB de
entrada, 100.000 entradas por arquivo ZIP/JAR e 512 MiB de expansão
cumulativa (arquivo externo e dependências internas). Rejeita links
simbólicos e detecta alterações observáveis de tamanho e metadados durante
a leitura. Hash e inventário usam os mesmos bytes. Antes de verificar CRC, também
rejeita entradas internas com caminhos absolutos ou ambíguos (segmentos
vazios, ponto ou dois-pontos, barras invertidas e controles ASCII),
criptografia, tipos UNIX especiais (incluindo links e FIFOs), tipos que
contradizem o nome e diretórios com conteúdo. A regra se aplica ao JAR
externo e às dependências diretas inventariadas. Diretórios regulares e
nomes Unicode válidos continuam aceitos. Não extrai entradas, não autentica
a autoria e não valida arquivos ZIP arbitrários contidos nas dependências. Esses limites reduzem
o risco de recursos excessivos, não substituem um sandbox. Mantenha o JAR
e seu diretório sob controle do operador. Com `--smoke`, uma segunda leitura
limitada deve coincidir com o SHA-256 do inventário; o serviço roda a cópia
privada temporária, que é removida ao finalizar. Isso não autentica autoria
nem protege contra outro processo com as mesmas permissões; não execute
JAR de origem desconhecida.

## Resumo do inventário

`python3 scripts/distribution.py target/microsservico-pagamentos-0.2.0.jar --summary-only`
emite JSON com `runtime_dependencies`, `dependencies_with_embedded_license`,
`dependencies_missing_embedded_license` e `embedded_notice_files`. A última
contagem inclui caminhos de licença e aviso reconhecidos no inventário, não
licenças únicas. A validação integral (incluindo versões) é preservada. Para
erros de inspeção previstos, o resumo termina com código 2 e diagnóstico
genérico; erros de sintaxe da CLI seguem argparse. Não imprime nomes,
caminhos, hashes ou conteúdo dos avisos no JSON. Não executa nem altera o
arquivo; é incompatível com `--smoke`. O relatório detalhado permanece o
padrão. As contagens podem revelar características do artefato; não são
certificação jurídica, auditoria de segurança nem proteção absoluta.

## Executar

Defina tokens de leitura e administração distintos, fortes e temporários
ou configure contas de demonstração separadas (veja README). Inicie:

```sh
java -jar target/microsservico-pagamentos-0.2.0.jar
```

O endereço padrão é http://127.0.0.1:8080. O servidor rejeita endereço
não loopback e console H2 ativo. Não encaminhe a porta, não utilize
informações financeiras reais e mantenha os tokens fora dos logs e arquivos.

## Encerrar, atualizar e retornar à versão anterior

Ctrl+C encerra o processo. O H2 padrão é em memória: registros e chaves
de idempotência são descartados inclusive em reinícios e troca de versão.
Guarde apenas o JAR anterior e o hash de origem; não tente copiar ou
restaurar bancos reais. A nova versão não migra um banco persistente anterior nem mantém os IDs internos usados por titulares em versões anteriores. Para rollback, pare o processo e inicie o JAR
anterior verificado com novos tokens. Não há recuperação de pagamentos
porque não há pagamentos reais. Consulte PRODUCTION_READINESS.md para
limites de armazenamento, identidade, privacidade, TLS e operação.

## Atualização de segurança

O Tomcat 11.0.30 substitui o 11.0.27 gerenciado pelo Spring Boot atual, seguindo os [avisos Apache](https://tomcat.apache.org/security-11.html). A validação rejeita versões divergentes dos módulos core, el e websocket. Não volte a versões vulneráveis. Isso não constitui auditoria integral das demais dependências nem prova que todos os cenários de CVE sejam alcançáveis pela configuração local.

A versão SnakeYAML 2.7 também está fixada, conforme [histórico oficial](https://github.com/snakeyaml/snakeyaml/blob/master/src/changes/changes.xml) (mudança #1115) e [Maven Central](https://central.sonatype.com/artifact/org.yaml/snakeyaml/versions). O pacote recusa dependência ausente, antiga ou misturada. Não se afirma exploração específica ou eliminação de todos os riscos.

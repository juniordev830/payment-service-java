# Payment Service Java

**Navegação** · [Limites de segurança e acesso](#limites-de-segurança-e-acesso) · [Tecnologias](#tecnologias) · [Requisitos](#requisitos) · [Código e estudo](docs/ENGENHARIA_REVERSA.md) · [API](docs/API.md)

Microsserviço demonstrativo para estudo de desenvolvimento backend com Java e Spring Boot. O projeto implementa uma API REST inicial para registrar e consultar pagamentos em banco H2, com persistência via Spring Data JPA e validação de entrada.

 > **Aviso:** este é um projeto de portfólio, não um sistema de pagamentos pronto para produção. Não movimenta dinheiro nem se integra a adquirentes ou gateways reais. Não envie dados de cartão ou informações financeiras reais.

## Limites de segurança e acesso

A API suporta dois modos locais de demonstração, mutuamente exclusivos: tokens compartilhados de leitura/administração ou [contas estáticas separadas](#acesso-individual-no-ambiente-local). Veja a [configuração de acesso](#acesso-aos-pagamentos). Apenas `GET /api/pagamentos/status` é público. O filtro exige autenticação por padrão em todas as demais requisições, inclusive rotas desconhecidas e variações de URL, evitando depender da interpretação do caminho bruto como fronteira de segurança. Ele também funciona quando a aplicação utiliza um context path.

A listagem é paginada (padrão: 20; máximo: 50 registros). No modo compartilhado, os tokens não representam usuários e não isolam pagamentos por proprietário: qualquer portador de um token de leitura ou administração pode consultar todos os registros demonstrativos. O modo por titular filtra todas as consultas e gravações pela conta autenticada. IDs públicos aleatórios e estáveis durante a sessão evitam revelar a sequência global do banco. O servidor embutido inicia em `127.0.0.1` por padrão e recusa escutar fora do loopback. O módulo do console web H2 não é incluído no pacote, mas o banco H2 permanece disponível. Não encaminhe esse serviço por um proxy público: a restrição de bind não impede um proxy local de expor a API. Antes de qualquer exposição remota, faltam identidade de produção, permissões granulares, armazenamento durável, controles de abuso, auditoria operacional e TLS.

## Mapa de arquitetura

```mermaid
flowchart TD
  subgraph MAPA["Serviço demonstrativo local"]
    Start("Inicialização loopback<br/>LocalOnlyServer.java")
    HTTP("HTTP local<br/>Spring MVC")
    Access("Filtro de acesso e titular<br/>PaymentAccessFilter.java")
    JSON("Validação de JSON<br/>JacksonRequestConfiguration.java")
    Controller("Validação de filtros e paginação decimal, criação idempotente e limite por titular<br/>PagamentoController.java")
    Repo("Consultas, capacidade e agregados por titular, bloqueio<br/>PagamentoRepository.java")
    DB("Banco H2, PK interna e recibo opaco<br/>Pagamento.java")
    DTO("Resposta pública<br/>PagamentoResponse.java")
    Start -->|"restringe escuta"| HTTP
    HTTP -->|"encaminha requisição"| Access
    Access -->|"autoriza consultas"| Controller
    Access -->|"autoriza escrita"| JSON
    JSON -->|"valida corpo"| Controller
    Controller -->|"lê ou registra"| Repo
    Repo -->|"executa JPA"| DB
    Controller -->|"somente campos públicos"| DTO
    Artifact("JAR de distribuição local")
    Package("Inventário local: JAR limitado, entradas seguras, hash e cópia verificada<br/>scripts/distribution.py")
    Artifact -->|"inspeção antes de distribuir"| Package
    Summary("Resumo de dependências sem identificadores")
    Package -->|"--summary-only"| Summary
  end
  classDef entry fill:#DCECFB,stroke:#587B9A,color:#172C42
  classDef gate fill:#FBE8D7,stroke:#A07146,color:#462D1A
  classDef persistence fill:#DDF2E6,stroke:#498467,color:#193B2C
  classDef domain fill:#F7DFE8,stroke:#9B6280,color:#43243A
  class Start,HTTP entry
  class Access,JSON gate
  class Controller,DTO,Package,Summary domain
  class Repo,DB persistence
  style MAPA fill:#e4e8fb,stroke:#9b8cba,color:#232642
  linkStyle default stroke:#51466e,stroke-width:2px
```

Fontes do mapa: [limite de escuta](src/main/java/br/com/joao/pagamentos/LocalOnlyServer.java),
[filtro](src/main/java/br/com/joao/pagamentos/PaymentAccessFilter.java),
[JSON](src/main/java/br/com/joao/pagamentos/JacksonRequestConfiguration.java),
[controlador](src/main/java/br/com/joao/pagamentos/PagamentoController.java) e
[repositório](src/main/java/br/com/joao/pagamentos/PagamentoRepository.java) e
[DTO de resposta](src/main/java/br/com/joao/pagamentos/PagamentoResponse.java).
Não há integração com gateway financeiro real.

## Tecnologias

- Java 17
- Spring Boot
- Maven Wrapper
- Spring Web MVC
- Spring Data JPA
- Jakarta Bean Validation
- H2 para desenvolvimento e testes
- JUnit 5

## Requisitos

- JDK 17
- O Maven Wrapper incluído no repositório

## Executar localmente

Clone o repositório:

```bash
git clone https://github.com/juniordev830/payment-service-java.git
cd payment-service-java
```

Windows PowerShell:

```powershell
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

Linux/macOS:

```bash
chmod +x mvnw
./mvnw test
./mvnw spring-boot:run
```

Por padrão, a aplicação inicia em `http://localhost:8080`.

## Endpoints disponíveis

| Método | Rota | Descrição |
|---|---|---|
| `GET` | `/api/pagamentos/status` | Verifica se o endpoint está respondendo |
| `GET` | `/api/pagamentos?page=0&size=20` | Lista pagamentos por página (página a partir de 0; tamanho de 1 a 50; máximo de 100.000 páginas) |
| `GET` | `/api/pagamentos?status=PENDENTE&page=0&size=20` | Filtra por status e mantém a mesma paginação e ordenação |
| `GET` | `/api/pagamentos?moeda=BRL&status=PENDENTE` | Filtra pelo código da moeda antes de paginar, com status opcional e sem distinguir maiúsculas |
| `GET` | `/api/pagamentos/resumo/capacidade` | Consulta limite, registros e vagas restantes na sessão local |
| `GET` | `/api/pagamentos/{id}` | Consulta um pagamento por ID |
| `POST` | `/api/pagamentos` | Registra um pagamento com status inicial `PENDENTE` |
| `PUT` | `/api/pagamentos/{id}/status` | Registra um desfecho demonstrativo com token de administração ou do próprio titular |

O parâmetro opcional `status` aceita `PENDENTE`, `APROVADO`, `RECUSADO` ou `CANCELADO`, com letras maiúsculas. Um valor desconhecido retorna HTTP `400 Bad Request`. O filtro usa a consulta paginada no banco. Na listagem e nos resumos, envie exclusivamente os parâmetros documentados para cada rota. Filtros escalares devem ser únicos e não vazios; nomes desconhecidos (inclusive grafias incorretas), valores repetidos (mesmo iguais) ou aliases com colchetes recebem HTTP 400 antes da consulta. A paginação aceita apenas algarismos ASCII de base decimal, sem sinal, espaços ou notação hexadecimal. O resumo geral e o resumo de capacidade não aceitam filtros. Os padrões de paginação e a ausência de restrição de status só se aplicam quando os parâmetros são omitidos.

### Exemplo de criação

```http
POST /api/pagamentos
Authorization: Bearer <PAYMENT_ADMIN_TOKEN>
Content-Type: application/json
Idempotency-Key: exemplo-operacao-ficticia-01
```

```json
{
  "valor": 49.90,
  "moeda": "BRL"
}
```

A API valida que o valor seja maior que zero, tenha no máximo duas casas decimais e que a moeda contenha três letras. O código normaliza a moeda para maiúsculas. O status inicial é definido pelo servidor; o cliente não pode escolher o estado do pagamento no corpo da requisição. Propriedades JSON duplicadas são recusadas com HTTP 400 antes de qualquer gravação. Consulte o [contrato da API](docs/API.md).

Resposta esperada para uma criação válida: HTTP `201 Created`, com o pagamento persistido, seu ID, status e horário de criação em UTC, com precisão de microssegundos. O mesmo instante
é retornado na consulta e não muda quando se registra um desfecho. O cabeçalho `Location: pagamentos/{id}` é relativo: resolva-o usando a URL do POST para consultar o registro com um token autorizado.

## Modelo de dados

Cada registro contém:

- `id`: identificador público. É a sequência original no modo compartilhado e um inteiro aleatório seguro para JavaScript no modo por titular (2^52 a 2^53−1). A sequência interna não é exposta nesse segundo modo.
- `valor`: valor monetário decimal, sem usar ponto flutuante binário.
- `moeda`: código de três letras, como `BRL`.
- `status`: `PENDENTE`, `APROVADO`, `RECUSADO` ou `CANCELADO`.
- `criadoEm`: data/hora de criação em UTC.

Para registrar um desfecho, envie `{"status":"APROVADO"}` à rota `PUT /api/pagamentos/{id}/status` com o token de administração (modo compartilhado) ou o token do próprio titular. Os desfechos aceitos são `APROVADO`, `RECUSADO` e `CANCELADO`. Repetir o mesmo desfecho retorna `200 OK`. Tentar trocar um desfecho já registrado retorna `409 Conflict`. O status representa uma decisão simulada neste serviço. Para evitar duplicação em tentativas de criação, use o cabeçalho opcional `Idempotency-Key` (1–128 caracteres ASCII alfanuméricos, ponto, sublinhado, til ou hífen; exatamente um cabeçalho). A primeira criação retorna `201`; repetir a chave com mesmo valor numérico e moeda normalizada retorna `200`, o mesmo `Location` e o estado **atual** do registro. Reusar a chave com valor ou moeda diferente retorna `409` sem criar outra entrada. Chave inválida ou duplicada retorna `400`. Sem chave, cada POST válido cria uma entrada enquanto houver capacidade. Gere uma chave aleatória por operação; não use dados financeiros, pessoais ou credenciais. Apenas o digest SHA-256 é armazenado, nunca retornado pela API. No modo por titular, a mesma chave em contas diferentes pertence a operações independentes. A proteção contra concorrência é para uma única instância deste serviço local; o H2 padrão é em memória e tanto registros quanto chaves desaparecem ao encerrar o processo.

Cada titular (ou o catálogo compartilhado) admite até 10.000 registros fictícios, incluindo desfechos terminais. O operador local pode reduzir o limite com `--payment.demo.max-records-per-owner=N` (1–10.000). Novos registros acima do limite recebem HTTP 507 sem remover entradas; consultas, desfechos e replays de chaves existentes continuam disponíveis (200 para corpo equivalente, 409 para divergente). A contagem e criação são serializadas na mesma instância, e a capacidade de um titular não consome a quota de outro. Não é um orçamento global de memória nem controle de taxa, carga ou duração das requisições; o número de titulares é definido pelo operador. Não há coordenação entre processos.

Consulte `GET /api/pagamentos/resumo/capacidade` com o token autorizado
de leitura (catálogo compartilhado) ou da própria conta. A resposta contém
somente `limite`, `registros` e `restantes` (contagens, não valores monetários).
Todos os estados consomem capacidade, inclusive cancelados; replays não criam
registros adicionais. A consulta não aceita filtros e recusa parâmetros com
HTTP 400 para evitar uma contagem parcial. É uma observação pontual, sem
reservar vaga: o POST verifica a capacidade novamente e pode retornar 507.
O número de vagas restantes nunca é negativo. Essas contagens ainda podem
revelar atividade e não devem ser divulgadas sem autorização.

## Testes

Execute a suíte com:

```bash
./mvnw test
```

No Windows PowerShell:

```powershell
.\mvnw.cmd test
```

A suíte JUnit 5 executa testes com Spring Boot, MockMvc e repositório JPA, incluindo HTTP real no loopback para repetição, conflitos, cabeçalhos inválidos e oito chamadas simultâneas com uma chave. Ela cobre persistência e consulta por ID, HTTP 201/400/404, normalização de moeda, rejeição de valores e moedas inválidos, impossibilidade de definir o status inicial pelo corpo da requisição e erros JSON de validação estruturados. Os testes de acesso cobrem tokens ausentes/inválidos, permissões de leitura, configuração inválida, context path e variações de URI com codificação e parâmetros de matriz. Testes HTTP reais em modo por titular verificam também recibos opacos, impossibilidade de consultar/alterar por PK interna, ausência de exposição cruzada, filtros, resumos e oito reenvios concorrentes com a mesma chave em duas contas.

## Próximas etapas

- Criar uma camada de serviço para separar regras de negócio do controlador.
- Evoluir as contas estáticas e o isolamento demonstrativo para identidade e permissões de produção antes de qualquer implantação remota.
- Expandir a padronização das respostas de erro (a validação e JSON malformado já possuem erros estruturados; recurso não encontrado retorna 404).
- Evoluir a idempotência por titular para persistência durável, validando múltiplas instâncias e recuperação após falhas.
- Homologar um provedor de identidade e a operação de produção antes de permitir acesso externo.
- Migrar de H2 para PostgreSQL em um ambiente de implantação.
- Integrar um provedor de pagamentos em ambiente sandbox, sem armazenar dados sensíveis de cartão.

## Autor

João Junior — estudante de Engenharia de Software, desenvolvendo projetos práticos de backend.

[GitHub: @juniordev830](https://github.com/juniordev830)


## Acesso aos pagamentos

No modo compartilhado, configure dois tokens aleatórios distintos de 32 a 8185 caracteres ASCII, no formato Bearer (letras, números, `-._~+/` e `=` somente no fim). Espaços, vírgulas e caracteres de controle são inválidos.

```bash
export PAYMENT_READ_TOKEN="substitua-por-um-token-aleatorio-com-32-bytes-ou-mais"
export PAYMENT_ADMIN_TOKEN="use-outro-token-aleatorio-com-32-bytes-ou-mais"
```

Envie exatamente um cabeçalho `Authorization: Bearer <token>`. Cabeçalhos duplicados ou acima de 8192 caracteres são rejeitados; o nome do esquema Bearer não diferencia maiúsculas e minúsculas e aceita um ou mais espaços entre o esquema e a credencial. Respostas de rotas protegidas recebem `Cache-Control: no-store` e `X-Content-Type-Options: nosniff`. O token de leitura autoriza GET e HEAD; o administrativo permite as operações implementadas, incluindo POST. Sem configuração válida, a API responde 503; credenciais ausentes ou inválidas recebem 401, e escrita com token de leitura recebe 403. `GET /api/pagamentos/status` é público. O console H2 deve permanecer desabilitado: se a configuração efetiva tentar ativá-lo, o servidor se recusa a iniciar, mesmo no loopback. Este protótipo continua restrito ao loopback e não deve ser publicado como serviço de pagamentos de produção sem identidade, auditoria, armazenamento e TLS adequados.


### Resumo por moeda (novo)

A API dispõe de **`GET /api/pagamentos/resumo/moeda?moeda=BRL`**, protegido pelo mesmo token de leitura (modo compartilhado) ou token do titular das consultas existentes. A moeda precisa conter exatamente três letras ASCII (maiúsculas ou minúsculas). O resultado inclui:

```json
{
  "moeda": "BRL",
  "quantidade": 2,
  "valorTotalRegistrado": 30.50
}
```

Os valores acima são **apenas ilustrativos**. A consulta faz a contagem e soma em uma única operação de agregação no banco; moedas sem registros retornam quantidade e valor zero. Parâmetros inválidos retornam HTTP 400, e ausência de autenticação retorna HTTP 401.

Use `status=APROVADO` (ou `PENDENTE`, `RECUSADO`, `CANCELADO`) para filtrar a soma pelos registros nesse estado. Sem o filtro, `valorTotalRegistrado` soma todos os status, inclusive **PENDENTE**. Não representa receitas liquidadas, saldo bancário nem dinheiro recebido. O projeto não cobra ou transfere recursos; é uma API educacional com H2.

### Resumo de todas as moedas

`GET /api/pagamentos/resumo/moedas` retorna uma lista ordenada por moeda
com os mesmos campos de cada resumo individual, apenas para moedas que
possuem registros do titular autenticado. Aceita o filtro opcional
`status=APROVADO` (ou outro estado válido), sem combinar valores entre
moedas diferentes nem converter câmbio. Uma única consulta agregada
no banco evita consultas separadas por moeda. Se não houver registros,
retorna `[]`. Status vazio, duplicado, alias `status[]` ou inválido
retorna HTTP 400. Os totais representam registros fictícios, não
liquidação, receita ou saldo real.

## Validação e manutenção

Consulte o [guia técnico de validação](docs/GUIA_DE_VALIDACAO.md) antes de alterar o código: ele reúne os comandos, casos de regressão e limites atuais do projeto.

## Código e roteiro de estudo

Como você preservaria os valores monetários ao adicionar uma nova moeda? O [guia de engenharia reversa](docs/ENGENHARIA_REVERSA.md) reúne o mapa dos módulos e uma pergunta técnica baseada no projeto.

## Candidato de distribuição local v0.2.0

O inventário lê somente arquivos regulares com tamanho limitado, calcula o hash dos mesmos bytes analisados e limita a expansão cumulativa das dependências. Rejeita nomes ambíguos de entradas, links e arquivos especiais internos, criptografia e diretórios com conteúdo antes da leitura CRC; não extrai arquivos. Com `--smoke`, a leitura é reconferida pelo SHA-256 do inventário e a execução usa uma cópia temporária privada, não o caminho de origem. Confira [construção reproduzível, execução do JAR, inventário de avisos e rollback](docs/DISTRIBUICAO_LOCAL.md) e [histórico](CHANGELOG.md). O pacote continua demonstrativo e não move dinheiro; os direitos dos componentes e a segurança operacional devem ser avaliados antes de distribuição comercial.

### Acesso individual no ambiente local

Para uma sessão de demonstração com contas separadas, remova PAYMENT_READ_TOKEN e PAYMENT_ADMIN_TOKEN do ambiente e defina PAYMENT_OWNER_TOKENS como uma lista de pares `identificador:hash` separados por vírgulas. Use identificadores estáveis, opacos e exclusivos de até 48 caracteres minúsculos, números, hífen ou sublinhado. Para cada conta, gere um token aleatório com `openssl rand -hex 32` e calcule o SHA-256 dos caracteres do token sem quebra de linha. Configure só o digest hexadecimal em letras minúsculas no servidor. O cliente envia o token original via Bearer. A mistura dos dois modos é rejeitada.

A conta pode registrar e atualizar somente seus próprios pagamentos fictícios. Listas, totais, chaves de idempotência e consultas por ID são isolados. A resposta e o `Location` de um pagamento usam um identificador aleatório opaco, único no banco e estável durante a sessão, em vez da sequência interna compartilhada. Ele não é uma credencial: todas as consultas e alterações ainda exigem o titular autenticado. Um identificador inexistente ou pertencente a outra conta retorna 404. O controle de acesso por recurso não implica ocultação de canais laterais de tempo ou capacidade.

O logger de autorização registra identificador opaco configurado e status HTTP observado quando o handler termina; erros propagados registram somente um desfecho genérico. Não use nomes ou dados pessoais como identificadores de conta. Não são registrados tokens, digests, chaves de idempotência ou corpos por esse logger. Fluxos com credencial inválida não ganham acesso. Para revogar ou rotacionar uma credencial, remova ou substitua seu digest e reinicie o serviço. Nunca atribua um identificador antigo a outra pessoa. O H2 de demonstração é volátil: registros e recibos anteriores deixam de existir ao reiniciar. A versão 0.2.0 não migra bancos persistentes nem converte identificadores antigos de proprietários; não a conecte a esses bancos sem migração explícita.

O acesso continua restrito ao loopback. Nenhum proxy, cofre de segredos ou provedor externo foi homologado.


### Resumo compartilhável do inventário local

```sh
python3 scripts/distribution.py target/microsservico-pagamentos-0.2.0.jar --summary-only
```

Valida integralmente o JAR e as versões exigidas das dependências, mas emite
somente as contagens de dependências, dependências com/sem licença incorporada
e arquivos de avisos encontrados. Não imprime nomes, caminhos ou hashes
no JSON, não executa o JAR nem modifica a origem. O modo não combina com
`--smoke`; use o inventário completo localmente para diagnóstico.
Os números descrevem arquivos encontrados, não conformidade jurídica,
segurança comprovada ou anonimização.

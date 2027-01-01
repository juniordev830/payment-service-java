# API — Siga o DTO de criação até o controlador, o repositório e a entidade Pagamento. A configuração do Spring e o pom.xml documentam a camada de persistência.

O Spring Boot abre a API local no loopback por padrão. O controlador encaminha as leituras e gravações ao repositório JPA. A configuração e eventuais dependências estão no README e no pom.xml.

| Recurso | Comportamento |
| --- | --- |
| `GET /api/pagamentos` | Lista registros do titular autenticado (ou do modo compartilhado) por data e sequência interna decrescentes. Aceita moeda, status, page (padrão 0) e size (padrão 20, máximo 50). |
| `GET /api/pagamentos/{id}` | Retorna um pagamento do titular autenticado. Id ausente ou de outra conta recebe 404. |
| `POST /api/pagamentos` | Registra valor de pelo menos 0,01, até dez dígitos inteiros e duas casas decimais, com código de moeda de três letras. Retorna 201, o registro criado e `Location` relativo à URL do POST. Opcionalmente, aceita `Idempotency-Key` (veja abaixo). |
| `PUT /api/pagamentos/{id}/status` | Registra um desfecho APROVADO, RECUSADO ou CANCELADO. PENDENTE recebe 400; transição conflitante recebe 409. |
| `GET /api/pagamentos/resumo/capacidade` | Retorna limite configurado, contagem de registros e vagas restantes do próprio catálogo. Sem parâmetros. |
| `GET /api/pagamentos/resumo` | Conta registros por status e no total. Sem parâmetros. |
| `GET /api/pagamentos/resumo/moeda` | Recebe moeda, opcionalmente `status` (enum em maiúsculas), e soma os registros correspondentes. Omitir o status inclui pendentes e todos os demais estados. |
| `GET /api/pagamentos/status` | Retorna a sinalização simples de disponibilidade. |

```bash
curl -H "Authorization: Bearer $PAYMENT_READ_TOKEN" \
  'http://127.0.0.1:8080/api/pagamentos?status=PENDENTE&size=10'
```

Na listagem (`page`, `size`, `status`, `moeda`), no resumo por moeda (`moeda`, `status`) e no resumo de todas as moedas (`status`), envie exclusivamente os parâmetros documentados para aquela rota. Envie no máximo um valor não vazio por filtro e use seu nome literal, sem colchetes. Nomes desconhecidos, filtros não suportados, parâmetros repetidos, inclusive iguais, vazios ou aliases de array retornam HTTP 400 antes de qualquer consulta. O resumo geral e o de capacidade rejeitam qualquer parâmetro. Os parâmetros page e size devem conter apenas algarismos ASCII decimais, sem sinal, espaços ou notação hexadecimal; os limites numéricos continuam aplicáveis. A omissão de filtros opcionais preserva os padrões documentados; status deve ser um valor exato do enum, sem espaços extras.

Apenas o status de disponibilidade é público. No modo compartilhado, POST e PUT exigem token administrativo; no modo por titular, cada operação exige a credencial da conta, com consultas e gravações limitadas aos respectivos registros. O campo público `id` permanece numérico, mas é um recibo opaco de 52 bits aleatórios no intervalo seguro para JavaScript (2^52 a 2^53−1) no modo por titular. O ID interno não é aceito nem serializado nesse modo. A versão 0.2.0 mantém os IDs originais no modo compartilhado. A representação sempre contém apenas `id`, `valor`, `moeda`, `status`, `criadoEm`. Repetir PUT com o mesmo desfecho é idempotente. POST sem chave cria uma nova entrada a cada chamada válida enquanto houver capacidade. O banco H2 padrão é em memória.

## Repetição segura de criação (escopo local)

| Solicitação autenticada como administrador ou titular | Resultado |
| --- | --- |
| Chave inédita, corpo válido e capacidade disponível | 201 com registro e Location |
| Chave inédita ou ausente, catálogo do titular cheio | 507 sem nova entrada |
| Mesma chave, mesmo valor numérico e mesma moeda (sem distinguir maiúsculas) | 200 com registro atual e mesmo Location |
| Mesma chave, valor ou moeda divergente | 409 sem criar outra entrada |
| Chave vazia, repetida em mais de um cabeçalho, inválida ou acima de 128 caracteres | 400 antes da gravação |

Envie uma chave ASCII aleatória de 1 a 128 caracteres no formato `[A-Za-z0-9._~-]+`, sem dados pessoais, credenciais ou informações financeiras. A comparação das chaves diferencia maiúsculas. A validação de corpo e a autorização continuam obrigatórias, inclusive no replay. A chave é guardada como digest SHA-256 exclusivo e não integra nenhuma representação JSON do pagamento. Em modo titular, `titular:chave` forma a entrada do digest, sem ambiguidades porque os dois componentes proíbem dois-pontos. Reutilizar a mesma chave em contas diferentes implica operações independentes. As criações são serializadas em uma única instância; não há garantia de replay entre processos ou reinícios com banco em memória. A chave não expira enquanto o registro existir. Cada titular (ou catálogo compartilhado) tem capacidade de 10.000 registros, configurável na faixa 1–10.000 com a propriedade local `payment.demo.max-records-per-owner`. A verificação ocorre sob o mesmo bloqueio de criação; todos os estados contam, inclusive cancelados. Não há remoção automática, e os replays e conflitos de chaves existentes são avaliados antes da capacidade. O limite não protege contra excesso global de requisições ou memória, nem coordena instâncias distribuídas. Antes de acessar pela internet são necessários identidade operacional, persistência durável, controles contra abuso e os demais critérios em [PRODUCTION_READINESS.md](PRODUCTION_READINESS.md).

A API recusa JSON com propriedades duplicadas (HTTP 400, erro genérico de corpo), antes de criar ou alterar qualquer registro. O valor é representado como BigDecimal. O resumo por moeda é uma soma de registros e inclui valores pendentes.

Implementação em [src/main/java/br/com/joao/pagamentos/PagamentoController.java](../src/main/java/br/com/joao/pagamentos/PagamentoController.java). [Guia do código](ENGENHARIA_REVERSA.md).


## Resumo agrupado de moedas (somente leitura)

`GET /api/pagamentos/resumo/moedas?status=PENDENTE` retorna HTTP 200
com uma lista de objetos `ResumoMoedaResponse`, em ordem alfabética,
para os grupos existentes do titular autenticado. Sem filtro, considera
todos os estados. Sem registros, retorna `[]`. Os campos são `moeda`,
`quantidade` e `valorTotalRegistrado`; não há soma ou conversão de
moedas diferentes. Uma única consulta agregada lê os grupos. Status
inválido, vazio, repetido ou alias `status[]` resulta em HTTP 400.
A autorização e as limitações locais são as mesmas do resumo individual.
Os valores são fictícios e não representam transferências, liquidação
ou saldo bancário.


## Consulta de capacidade (somente leitura)

`GET /api/pagamentos/resumo/capacidade` retorna, por exemplo, no cenário fictício:

```json
{"limite":3,"registros":1,"restantes":2}
```

Uma única contagem no banco considera todos os estados do titular autenticado
ou somente o catálogo compartilhado no modo de tokens. Sem valores monetários,
IDs ou campos individuais. Qualquer parâmetro de consulta recebe HTTP 400.
A autorização é obrigatória e a resposta usa `Cache-Control: no-store`.
É uma fotografia momentânea: não reserva a próxima criação nem substitui a
verificação de capacidade do POST. Contagens são potencialmente sensíveis.

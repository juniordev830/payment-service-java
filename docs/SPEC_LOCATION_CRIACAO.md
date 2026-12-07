# Localização do pagamento após criação

Ao registrar um pagamento de demonstração, o cliente pode consultar o recurso criado sem montar a URL a partir do corpo.

## Critérios de aceitação

1. `POST /api/pagamentos` autorizado e válido mantém o `201 Created` e o corpo JSON e fornece `Location: pagamentos/{id}`, uma referência relativa à URI da requisição.
2. Ao resolver `Location` contra a URI do POST, um GET autorizado retorna o mesmo ID, inclusive com caminho de contexto.
3. Um POST inválido não anuncia um recurso criado. Não mudam as regras de validação, autenticação ou persistência, e o cabeçalho não contém host, credenciais nem parâmetros da requisição.

A cobertura passa pela rota Spring MVC e sua leitura subsequente, com dados e tokens de teste.

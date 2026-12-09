# Resumo demonstrativo por moeda e status

`GET /api/pagamentos/resumo/moeda?moeda=ZZZ&status=APROVADO` totaliza
registros daquela moeda e daquele status, sem misturar estados ou
moedas. A opção é exata e aceita os mesmos quatro estados da lista;
vazio ou inválido retorna 400. Omitir preserva o resumo anterior de
todos os estados. Nenhum resultado retorna quantidade e valor zero.

A contagem e soma vêm da mesma consulta; os três campos JSON e as
regras de acesso não mudam. São apenas registros sintéticos, não receita
ou pagamento real.

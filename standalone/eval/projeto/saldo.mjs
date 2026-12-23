export function saldo(eventos) {
  let valor = 0
  for (const e of eventos) valor += e.centavos
  return valor
}

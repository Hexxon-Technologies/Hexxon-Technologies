'use strict'

// Somente o primeiro canal do microfone. A saída do nó permanece em silêncio.
class Captura extends AudioWorkletProcessor {
  process(inputs) {
    const audio=inputs[0]?.[0]
    if (audio) this.port.postMessage(audio)
    return true
  }
}
registerProcessor('captura-hexxon',Captura)

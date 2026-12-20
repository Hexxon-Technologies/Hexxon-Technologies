package br.com.hexxon.admin;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConsultaLocalTest {
    @Test void recusaAmbienteExterno() {
        assertThrows(IllegalArgumentException.class, () -> new ConsultaLocal(null, "producao"));
    }

    @Test void aceitaApenasOsDoisPerfisDeEnsaio() {
        for (var perfil : java.util.List.of("dev","homologacao")) {
            assertDoesNotThrow(() -> new ConsultaLocal(null, perfil));
        }
    }
}

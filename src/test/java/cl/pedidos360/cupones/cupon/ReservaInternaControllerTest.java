package cl.pedidos360.cupones.cupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.pedidos360.cupones.config.SecurityConfig;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(ReservaInternaController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "cupones.internal-token=token-interno-de-prueba")
class ReservaInternaControllerTest {

    private static final String TOKEN = "token-interno-de-prueba";
    private static final String HEADER = "X-P360-Cupon-Internal";

    @Autowired MockMvc mvc;

    @MockBean CuponReservaService servicio;
    @MockBean JwtDecoder jwtDecoder;

    private String cuerpo(UUID ordenId) {
        return "{\"ordenId\":\"" + ordenId + "\",\"codigo\":\"cod10\"}";
    }

    @Test
    void post_conTokenCorrecto_reservaYrespondeCodigoYdescuento() throws Exception {
        UUID ordenId = UUID.randomUUID();
        when(servicio.reservar(ordenId, "cod10"))
            .thenReturn(new CuponReservaService.Resultado("COD10", 10));

        // Sin JWT: el token interno no depende de los roles publicos.
        mvc.perform(post("/cupones/interno/reservas")
                .header(HEADER, TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo(ordenId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.codigo").value("COD10"))
            .andExpect(jsonPath("$.descuentoPct").value(10));

        verify(servicio).reservar(ordenId, "cod10");
    }

    @Test
    void post_sinHeader_retorna401SinTocarServicio() throws Exception {
        mvc.perform(post("/cupones/interno/reservas")
                .contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo(UUID.randomUUID())))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(servicio);
    }

    @Test
    void post_conJwtClientePeroSinTokenInterno_retorna401() throws Exception {
        mvc.perform(post("/cupones/interno/reservas")
                .contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo(UUID.randomUUID()))
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Cliente"))))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(servicio);
    }

    @Test
    void delete_conTokenCorrecto_liberaYresponde204() throws Exception {
        UUID ordenId = UUID.randomUUID();

        mvc.perform(delete("/cupones/interno/reservas/" + ordenId).header(HEADER, TOKEN))
            .andExpect(status().isNoContent());

        verify(servicio).liberar(ordenId);
    }

    @Test
    void delete_tokenIncorrecto_retorna401SinLiberar() throws Exception {
        mvc.perform(delete("/cupones/interno/reservas/" + UUID.randomUUID())
                .header(HEADER, "token-que-no-es"))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(servicio);
    }

    @Test
    void tokenValido_esExactoYFallaCerradoSinConfiguracion() {
        assertThat(ReservaInternaController.tokenValido("secreto", "secreto")).isTrue();
        assertThat(ReservaInternaController.tokenValido("secreto", "Secreto")).isFalse();
        assertThat(ReservaInternaController.tokenValido("secreto", "otra-cosa")).isFalse();
        assertThat(ReservaInternaController.tokenValido("secreto", null)).isFalse();
        assertThat(ReservaInternaController.tokenValido(null, "secreto")).isFalse();
        assertThat(ReservaInternaController.tokenValido("", "")).isFalse();
        assertThat(ReservaInternaController.tokenValido("   ", "   ")).isFalse();
    }

    @Test
    void sinTokenConfigurado_cualquierHeaderEsRechazado() {
        var controller = new ReservaInternaController(servicio, "");

        assertThatThrownBy(() -> controller.reservar("cualquier-cosa",
                new ReservarCuponRequest(UUID.randomUUID(), "COD10")))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
            .isEqualTo(401);
        verifyNoInteractions(servicio);
    }
}

package com.example.movittecapi.controller;

import com.example.movittecapi.service.NotificacionPartidosService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * POST /dispositivos        la app registra su token de Firebase (al abrir Inicio)
 * POST /dispositivos/baja   la app borra su token (al cerrar sesión)
 * POST /notificaciones/revisar y /notificaciones/probar   solo para el admin, con el encabezado X-Admin-Clave
 *     (la clave es la variable de entorno ADMIN_NOTIF_CLAVE; sin esa variable quedan desactivados)
 */
@RestController
@CrossOrigin(origins = "*")
public class DispositivoController {

    public record RegistroDispositivo(Integer idUsuario, String token) {
    }

    public record BajaDispositivo(String token) {
    }

    @PersistenceContext
    private EntityManager em;

    private final NotificacionPartidosService notificaciones;

    public DispositivoController(NotificacionPartidosService notificaciones) {
        this.notificaciones = notificaciones;
    }

    @PostMapping("/dispositivos")
    @Transactional
    public ResponseEntity<?> registrar(@RequestBody RegistroDispositivo r) {
        String token = r.token() == null ? "" : r.token().trim();
        if (r.idUsuario() == null || token.length() < 20 || token.length() > 4096) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", "Datos inválidos"));
        }
        int existe = em.createNativeQuery("SELECT 1 FROM usuarios WHERE id_usuario = ?1 AND activo = TRUE")
                .setParameter(1, r.idUsuario()).getResultList().size();
        if (existe == 0) {
            return ResponseEntity.status(403).body(Map.of("mensaje", "Usuario no válido"));
        }
        em.createNativeQuery("INSERT INTO dispositivos (token, id_usuario, actualizado) VALUES (?1, ?2, now()) "
                        + "ON CONFLICT (token) DO UPDATE SET id_usuario = EXCLUDED.id_usuario, actualizado = now()")
                .setParameter(1, token)
                .setParameter(2, r.idUsuario())
                .executeUpdate();
        return ResponseEntity.ok(Map.of("mensaje", "ok"));
    }

    @PostMapping("/dispositivos/baja")
    @Transactional
    public ResponseEntity<?> baja(@RequestBody BajaDispositivo r) {
        if (r.token() != null && !r.token().isBlank()) {
            em.createNativeQuery("DELETE FROM dispositivos WHERE token = ?1")
                    .setParameter(1, r.token().trim()).executeUpdate();
        }
        return ResponseEntity.ok(Map.of("mensaje", "ok"));
    }

    @PostMapping("/notificaciones/revisar")
    public ResponseEntity<?> revisar(@RequestHeader(value = "X-Admin-Clave", required = false) String clave) {
        ResponseEntity<?> rechazo = validar(clave);
        if (rechazo != null) return rechazo;
        NotificacionPartidosService.Resumen r = notificaciones.revisar();
        return ResponseEntity.ok(Map.of(
                "partidosAvisados", r.partidosAvisados(),
                "pushEnviados", r.pushEnviados(),
                "nota", r.nota()));
    }

    @PostMapping("/notificaciones/probar")
    public ResponseEntity<?> probar(@RequestHeader(value = "X-Admin-Clave", required = false) String clave,
                                    @RequestParam Integer idUsuario) {
        ResponseEntity<?> rechazo = validar(clave);
        if (rechazo != null) return rechazo;
        return ResponseEntity.ok(Map.of("pushEnviados", notificaciones.probar(idUsuario)));
    }

    private ResponseEntity<?> validar(String clave) {
        String esperada = System.getenv("ADMIN_NOTIF_CLAVE");
        if (esperada == null || esperada.isBlank()) {
            return ResponseEntity.status(404).body(Map.of("mensaje", "No disponible"));
        }
        boolean ok = clave != null && MessageDigest.isEqual(
                clave.getBytes(StandardCharsets.UTF_8), esperada.getBytes(StandardCharsets.UTF_8));
        return ok ? null : ResponseEntity.status(401).body(Map.of("mensaje", "Clave incorrecta"));
    }
}

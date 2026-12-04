package com.example.movittecapi.controller;

import com.example.movittecapi.service.RecuperacionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** POST /auth/recuperar  y  POST /auth/restablecer (los usa la pantalla "Recuperar contraseña" de la app). */
@RestController
@RequestMapping("/auth")
@CrossOrigin(origins = "*")
public class RecuperacionController {

    private final RecuperacionService servicio;

    public RecuperacionController(RecuperacionService servicio) {
        this.servicio = servicio;
    }

    public static class RecuperarRequest {
        private String correo;

        public String getCorreo() { return correo; }

        public void setCorreo(String correo) { this.correo = correo; }
    }

    public static class RestablecerRequest {
        private String correo;
        private String codigo;
        private String contrasena;

        public String getCorreo() { return correo; }

        public void setCorreo(String correo) { this.correo = correo; }

        public String getCodigo() { return codigo; }

        public void setCodigo(String codigo) { this.codigo = codigo; }

        public String getContrasena() { return contrasena; }

        public void setContrasena(String contrasena) { this.contrasena = contrasena; }
    }

    private static String limpiarCorreo(String c) {
        return c == null ? "" : c.trim().toLowerCase();
    }

    @PostMapping("/recuperar")
    public ResponseEntity<?> recuperar(@RequestBody RecuperarRequest request) {
        String correo = limpiarCorreo(request.getCorreo());
        if (!correo.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", "Correo inválido"));
        }
        servicio.solicitar(correo);
        return ResponseEntity.ok(Map.of("mensaje", RecuperacionService.MENSAJE_SOLICITUD));
    }

    @PostMapping("/restablecer")
    public ResponseEntity<?> restablecer(@RequestBody RestablecerRequest request) {
        String correo = limpiarCorreo(request.getCorreo());
        String codigo = request.getCodigo() == null ? "" : request.getCodigo().trim();
        String contrasena = request.getContrasena() == null ? "" : request.getContrasena();

        if (!correo.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", "Correo inválido"));
        }
        if (!codigo.matches("\\d{6}")) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", "El código debe tener 6 dígitos"));
        }
        if (contrasena.length() < 6 || contrasena.length() > 72) {
            return ResponseEntity.badRequest()
                    .body(Map.of("mensaje", "La contraseña debe tener entre 6 y 72 caracteres"));
        }

        RecuperacionService.Resultado r = servicio.restablecer(correo, codigo, contrasena);
        return r.ok()
                ? ResponseEntity.ok(Map.of("mensaje", r.mensaje()))
                : ResponseEntity.badRequest().body(Map.of("mensaje", r.mensaje()));
    }
}

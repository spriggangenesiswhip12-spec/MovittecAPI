package com.example.movittecapi.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Recuperación de contraseña por código de 6 dígitos enviado al correo.
 * - El código se guarda con hash (SHA-256), vence en 15 min y permite 5 intentos.
 * - Solo se acepta 1 solicitud por usuario cada 60 s.
 * - La respuesta de /auth/recuperar es siempre la misma (no revela si el correo existe).
 * - El correo se envía por la API HTTPS de Brevo (no usa puertos SMTP, que Render puede bloquear).
 */
@Service
public class RecuperacionService {

    public static final String MENSAJE_SOLICITUD =
            "Si el correo está registrado, te enviamos un código de 6 dígitos. Vence en 15 minutos.";

    private static final int MINUTOS_VIGENCIA = 15;
    private static final int MAX_INTENTOS = 5;

    @PersistenceContext
    private EntityManager em;

    private final SecureRandom azar = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** Resultado de restablecer: mensaje + si fue exitoso. */
    public record Resultado(boolean ok, String mensaje) {
    }

    // ------------------------------------------------------------------ paso 1

    @Transactional
    public void solicitar(String correo) {
        List<?> usuarios = em.createNativeQuery(
                        "SELECT id_usuario, COALESCE(nombre, '') FROM usuarios "
                                + "WHERE lower(correo) = ?1 AND activo = TRUE")
                .setParameter(1, correo)
                .getResultList();
        if (usuarios.isEmpty()) return;

        Object[] fila = (Object[]) usuarios.get(0);
        int idUsuario = ((Number) fila[0]).intValue();
        String nombre = String.valueOf(fila[1]);

        Number recientes = (Number) em.createNativeQuery(
                        "SELECT COUNT(*) FROM recuperacion_contrasena "
                                + "WHERE id_usuario = ?1 AND creado > now() - interval '60 seconds'")
                .setParameter(1, idUsuario)
                .getSingleResult();
        if (recientes.intValue() > 0) return; // anti-spam

        em.createNativeQuery("UPDATE recuperacion_contrasena SET usado = TRUE WHERE id_usuario = ?1 AND usado = FALSE")
                .setParameter(1, idUsuario)
                .executeUpdate();

        String codigo = String.format("%06d", azar.nextInt(1_000_000));
        em.createNativeQuery(
                        "INSERT INTO recuperacion_contrasena (id_usuario, codigo_hash, expira) "
                                + "VALUES (?1, ?2, now() + interval '" + MINUTOS_VIGENCIA + " minutes')")
                .setParameter(1, idUsuario)
                .setParameter(2, hash(idUsuario, codigo))
                .executeUpdate();

        // el envío no bloquea la respuesta (así tampoco se nota si el correo existe)
        CompletableFuture.runAsync(() -> enviarCorreo(correo, nombre, codigo));
    }

    // ------------------------------------------------------------------ paso 2

    @Transactional
    public Resultado restablecer(String correo, String codigo, String contrasenaNueva) {
        List<?> filas = em.createNativeQuery(
                        "SELECT r.id, r.id_usuario, r.codigo_hash, r.intentos "
                                + "FROM recuperacion_contrasena r JOIN usuarios u ON u.id_usuario = r.id_usuario "
                                + "WHERE lower(u.correo) = ?1 AND u.activo = TRUE AND r.usado = FALSE AND r.expira > now() "
                                + "ORDER BY r.id DESC LIMIT 1")
                .setParameter(1, correo)
                .getResultList();
        if (filas.isEmpty()) return new Resultado(false, "Código inválido o vencido. Solicita uno nuevo.");

        Object[] fila = (Object[]) filas.get(0);
        int idRecuperacion = ((Number) fila[0]).intValue();
        int idUsuario = ((Number) fila[1]).intValue();
        String hashGuardado = String.valueOf(fila[2]);
        int intentos = ((Number) fila[3]).intValue();

        if (intentos >= MAX_INTENTOS) {
            marcarUsado(idRecuperacion);
            return new Resultado(false, "Demasiados intentos. Solicita un código nuevo.");
        }

        boolean coincide = MessageDigest.isEqual(
                hash(idUsuario, codigo).getBytes(StandardCharsets.UTF_8),
                hashGuardado.getBytes(StandardCharsets.UTF_8));
        if (!coincide) {
            em.createNativeQuery("UPDATE recuperacion_contrasena SET intentos = intentos + 1 WHERE id = ?1")
                    .setParameter(1, idRecuperacion)
                    .executeUpdate();
            return new Resultado(false, "Código incorrecto");
        }

        em.createNativeQuery("UPDATE usuarios SET contrasena = ?1 WHERE id_usuario = ?2")
                .setParameter(1, codificarContrasena(contrasenaNueva))
                .setParameter(2, idUsuario)
                .executeUpdate();
        marcarUsado(idRecuperacion);
        return new Resultado(true, "Contraseña actualizada. Ya puedes iniciar sesión.");
    }

    private void marcarUsado(int idRecuperacion) {
        em.createNativeQuery("UPDATE recuperacion_contrasena SET usado = TRUE WHERE id = ?1")
                .setParameter(1, idRecuperacion)
                .executeUpdate();
    }

    /**
     * Igual que /auth/registro y /auth/login de esta API: la contraseña se guarda y se compara
     * en texto plano. Si algún día cifras las contraseñas, cambia AQUÍ y en esos dos lugares
     * (y en EstadoUsuarioController y el panel de NetBeans, que también comparan en texto plano).
     */
    private String codificarContrasena(String plana) {
        return plana;
    }

    // ------------------------------------------------------------------ utilidades

    private static String hash(int idUsuario, String codigo) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest((idUsuario + ":" + codigo).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String html(String texto) {
        return texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Envía el código con la API de Brevo. Variables de entorno: BREVO_API_KEY, MAIL_REMITENTE, MAIL_NOMBRE. */
    private void enviarCorreo(String destino, String nombre, String codigo) {
        String apiKey = System.getenv("BREVO_API_KEY");
        String remitente = System.getenv("MAIL_REMITENTE");
        String nombreRemitente = System.getenv().getOrDefault("MAIL_NOMBRE", "Ligax7");
        if (apiKey == null || apiKey.isBlank() || remitente == null || remitente.isBlank()) {
            System.err.println("[recuperación] Falta BREVO_API_KEY o MAIL_REMITENTE: no se envió el correo.");
            return;
        }
        try {
            String contenido = "<div style=\"font-family:Arial,sans-serif;max-width:420px\">"
                    + "<h2 style=\"color:#006633\">⚽ Ligax7</h2>"
                    + "<p>Hola " + html(nombre) + ",</p>"
                    + "<p>Tu código para recuperar la contraseña es:</p>"
                    + "<p style=\"font-size:32px;font-weight:bold;letter-spacing:6px\">" + codigo + "</p>"
                    + "<p>Vence en " + MINUTOS_VIGENCIA + " minutos. Si tú no lo pediste, ignora este mensaje.</p>"
                    + "</div>";

            String cuerpo = "{"
                    + "\"sender\":{\"name\":" + json(nombreRemitente) + ",\"email\":" + json(remitente) + "},"
                    + "\"to\":[{\"email\":" + json(destino) + "}],"
                    + "\"subject\":" + json("Tu código para recuperar la contraseña de Ligax7") + ","
                    + "\"htmlContent\":" + json(contenido)
                    + "}";

            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.brevo.com/v3/smtp/email"))
                    .timeout(Duration.ofSeconds(20))
                    .header("accept", "application/json")
                    .header("content-type", "application/json")
                    .header("api-key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(cuerpo))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 300) {
                System.err.println("[recuperación] Brevo respondió " + res.statusCode() + ": " + res.body());
            }
        } catch (Exception e) {
            System.err.println("[recuperación] No se pudo enviar el correo: " + e.getMessage());
        }
    }
}

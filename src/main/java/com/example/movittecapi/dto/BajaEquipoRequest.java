package com.example.movittecapi.dto;

/** El jugador se deslinda de un equipo; confirma con su contraseña porque los jugadores no usan token. */
public record BajaEquipoRequest(String contrasena) {
}

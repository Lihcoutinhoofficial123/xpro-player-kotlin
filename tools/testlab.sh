#!/usr/bin/env bash
# Cobertura em APARELHO FÍSICO REAL — Firebase Test Lab (Spark, grátis:
# 10 execuções virtuais + 5 físicas/dia por projeto).
#
# Roda os MESMOS testes instrumentados do portão AVD (telas desenhadas,
# soak, Home com catálogo grande de 30 mil filmes) num aparelho físico
# do Google. O teste da lista real NÃO roda aqui de propósito: passar
# host/usuário/senha como argumento pro gcloud exporia o segredo em
# linha de comando/histórico — lista real fica no CI (segredos do
# GitHub, mascarados). Aqui o RealListAvdTest se pula sozinho.
#
# Pré-requisitos (toque único do Willian, ver TESTLAB.md):
#   gcloud instalado e autenticado numa conta com acesso ao projeto
#   will-player-tv, APIs Cloud Testing + Cloud Tool Results ativas.
set -euo pipefail

PROJECT="${FIREBASE_PROJECT:-will-player-tv}"
APP_APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
TEST_APK="${2:-app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}"
# Aparelho físico representativo (trocar conforme o catálogo do dia:
# gcloud firebase test android models list --filter="formFactor=PHONE")
DEVICE="${TESTLAB_DEVICE:-model=panther,version=34,locale=pt_BR,orientation=portrait}"

gcloud firebase test android run \
  --project "$PROJECT" \
  --type instrumentation \
  --app "$APP_APK" \
  --test "$TEST_APK" \
  --device "$DEVICE" \
  --test-targets "package com.streamplayer.app.drawgate" \
  --timeout 30m

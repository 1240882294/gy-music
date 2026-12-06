package main

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// 极简自签 token：payload.signature，HMAC-SHA256。
// payload = username|role|expUnix
// 不引第三方 JWT 库；后续换 PASETO/JWT 时只改本文件。

const tokenTTL = 7 * 24 * time.Hour

type ctxKey string

const (
	ctxUser ctxKey = "user"
	ctxRole ctxKey = "role"
)

func (a *App) signToken(user, role string) string {
	exp := time.Now().Add(tokenTTL).Unix()
	payload := fmt.Sprintf("%s|%s|%d", user, role, exp)
	mac := hmac.New(sha256.New, []byte(a.cfg.Secret))
	mac.Write([]byte(payload))
	sig := base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
	return base64.RawURLEncoding.EncodeToString([]byte(payload)) + "." + sig
}

func (a *App) verifyToken(token string) (name, role string, err error) {
	if token == "" {
		return "", "", errors.New("missing token")
	}
	parts := strings.SplitN(token, ".", 2)
	if len(parts) != 2 {
		return "", "", errors.New("malformed token")
	}
	raw, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return "", "", errors.New("malformed payload")
	}
	mac := hmac.New(sha256.New, []byte(a.cfg.Secret))
	mac.Write(raw)
	want := base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
	if !hmac.Equal([]byte(want), []byte(parts[1])) {
		return "", "", errors.New("bad signature")
	}

	kv := strings.Split(string(raw), "|")
	if len(kv) != 3 {
		return "", "", errors.New("malformed payload")
	}
	exp, perr := strconv.ParseInt(kv[2], 10, 64)
	if perr != nil || time.Now().Unix() > exp {
		return "", "", errors.New("token expired")
	}
	return kv[0], kv[1], nil
}

func nameOf(r *http.Request) string {
	v, _ := r.Context().Value(ctxUser).(string)
	return v
}

func roleOf(r *http.Request) string {
	v, _ := r.Context().Value(ctxRole).(string)
	return v
}

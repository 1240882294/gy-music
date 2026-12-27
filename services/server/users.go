package main

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"

	"golang.org/x/crypto/bcrypt"
)

type User struct {
	ID          int64      `json:"id"`
	Username    string     `json:"username"`
	DisplayName string     `json:"displayName"`
	Role        string     `json:"role"`
	CreatedAt   time.Time  `json:"createdAt"`
	LastLoginAt *time.Time `json:"lastLoginAt,omitempty"`
	// LibraryAccess：这个账号能不能读服务器本地曲库。
	// 管理员恒为可用，这里的值只对普通用户有意义。
	LibraryAccess bool `json:"libraryAccess"`
}

func (a *App) ensureAdmin(ctx context.Context) error {
	var n int
	if err := a.db.QueryRowContext(ctx, `SELECT count(*) FROM users`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(a.cfg.AdminPass), bcrypt.DefaultCost)
	if err != nil {
		return err
	}
	_, err = a.db.ExecContext(ctx, `
		INSERT INTO users (username, display_name, role, password_hash)
		VALUES ($1, $2, 'admin', $3)`, a.cfg.AdminUser, a.cfg.AdminUser, string(hash))
	return err
}

func (a *App) findUserByName(ctx context.Context, name string) (User, string, error) {
	var u User
	var hash string
	err := a.db.QueryRowContext(ctx, `
		SELECT id, username, display_name, role, password_hash, created_at, last_login_at, library_access
		FROM users WHERE lower(username) = lower($1)`, name).
		Scan(&u.ID, &u.Username, &u.DisplayName, &u.Role, &hash, &u.CreatedAt, &u.LastLoginAt, &u.LibraryAccess)
	return u, hash, err
}

func (a *App) touchLogin(ctx context.Context, id int64) {
	_, _ = a.db.ExecContext(ctx, `UPDATE users SET last_login_at = now() WHERE id = $1`, id)
}

// ---------------------------------------------------------------- handlers

func (a *App) handleListUsers(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT id, username, display_name, role, created_at, last_login_at, library_access
		FROM users ORDER BY id`)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	out := []User{}
	for rows.Next() {
		var u User
		if err := rows.Scan(&u.ID, &u.Username, &u.DisplayName, &u.Role, &u.CreatedAt, &u.LastLoginAt, &u.LibraryAccess); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		out = append(out, u)
	}
	writeJSON(w, 200, map[string]any{"items": out})
}

func (a *App) handleCreateUser(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	var in struct {
		Username      string `json:"username"`
		Password      string `json:"password"`
		DisplayName   string `json:"displayName"`
		Role          string `json:"role"`
		LibraryAccess *bool  `json:"libraryAccess"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	in.Username = strings.TrimSpace(in.Username)
	if len(in.Username) < 2 {
		writeErr(w, 400, "invalid_username", "用户名至少 2 个字符")
		return
	}
	if len(in.Password) < 6 {
		writeErr(w, 400, "weak_password", "密码至少 6 位")
		return
	}
	if in.Role != "admin" {
		in.Role = "user"
	}
	if in.DisplayName == "" {
		in.DisplayName = in.Username
	}

	hash, err := bcrypt.GenerateFromPassword([]byte(in.Password), bcrypt.DefaultCost)
	if err != nil {
		writeErr(w, 500, "hash_error", err.Error())
		return
	}

	var u User
	allow := in.LibraryAccess != nil && *in.LibraryAccess
	if in.Role == "admin" {
		allow = true // 管理员恒可读，库里存一份真值，降级后语义也一致
	}
	err = a.db.QueryRowContext(r.Context(), `
		INSERT INTO users (username, display_name, role, password_hash, library_access)
		VALUES ($1, $2, $3, $4, $5)
		RETURNING id, username, display_name, role, created_at, library_access`,
		in.Username, in.DisplayName, in.Role, string(hash), allow).
		Scan(&u.ID, &u.Username, &u.DisplayName, &u.Role, &u.CreatedAt, &u.LibraryAccess)
	if err != nil {
		if strings.Contains(err.Error(), "duplicate key") {
			writeErr(w, http.StatusConflict, "username_taken", "用户名已存在")
			return
		}
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 201, u)
}

func (a *App) handleUpdateUser(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}
	var in struct {
		Password      string `json:"password"`
		DisplayName   string `json:"displayName"`
		Role          string `json:"role"`
		LibraryAccess *bool  `json:"libraryAccess"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	if in.Password != "" && len(in.Password) < 6 {
		writeErr(w, 400, "weak_password", "密码至少 6 位")
		return
	}

	// 不允许把最后一个管理员降级
	if in.Role == "user" {
		var admins int
		_ = a.db.QueryRowContext(r.Context(), `SELECT count(*) FROM users WHERE role = 'admin'`).Scan(&admins)
		var curRole string
		_ = a.db.QueryRowContext(r.Context(), `SELECT role FROM users WHERE id = $1`, id).Scan(&curRole)
		if curRole == "admin" && admins <= 1 {
			writeErr(w, 400, "last_admin", "不能降级最后一个管理员")
			return
		}
	}

	if in.Password != "" {
		hash, err := bcrypt.GenerateFromPassword([]byte(in.Password), bcrypt.DefaultCost)
		if err != nil {
			writeErr(w, 500, "hash_error", err.Error())
			return
		}
		if _, err := a.db.ExecContext(r.Context(), `UPDATE users SET password_hash = $1 WHERE id = $2`, string(hash), id); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
	}
	if in.DisplayName != "" {
		_, _ = a.db.ExecContext(r.Context(), `UPDATE users SET display_name = $1 WHERE id = $2`, in.DisplayName, id)
	}
	if in.Role == "admin" || in.Role == "user" {
		_, _ = a.db.ExecContext(r.Context(), `UPDATE users SET role = $1 WHERE id = $2`, in.Role, id)
		// 角色变了，立刻让 token 校验缓存失效，否则降级要等 5 秒才生效
		var uname string
		if err := a.db.QueryRowContext(r.Context(), `SELECT username FROM users WHERE id = $1`, id).Scan(&uname); err == nil {
			a.dropRole(uname)
		}
	}
	// 管理员恒可读；普通用户按这一列判断
	if in.LibraryAccess != nil {
		allow := *in.LibraryAccess
		var curRole string
		_ = a.db.QueryRowContext(r.Context(), `SELECT role FROM users WHERE id = $1`, id).Scan(&curRole)
		if curRole == "admin" {
			allow = true
		}
		if _, err := a.db.ExecContext(r.Context(), `UPDATE users SET library_access = $1 WHERE id = $2`, allow, id); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		a.invalidateLibraryAccess()
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (a *App) handleDeleteUser(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}
	if nameOf(r) == "" {
		writeErr(w, 401, "unauthorized", "未登录")
		return
	}
	// 不能删自己
	var selfID int64
	if err := a.db.QueryRowContext(r.Context(), `SELECT id FROM users WHERE lower(username)=lower($1)`, nameOf(r)).Scan(&selfID); err == nil && selfID == id {
		writeErr(w, 400, "self_delete", "不能删除当前登录账号")
		return
	}
	res, err := a.db.ExecContext(r.Context(), `DELETE FROM users WHERE id = $1`, id)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		writeErr(w, 404, "not_found", "用户不存在")
		return
	}
	a.dropAllRoles() // 删号后旧 token 立即失效（缓存按用户名索引，直接整表清）
	writeJSON(w, 200, map[string]any{"ok": true})
}

// 登录失败的两类业务原因。handler 按它们给出不同的提示，
// 不再把「密码错」「账号不存在」和数据库故障混成一句含糊的 401。
var (
	errUserNotFound  = errors.New("账号不存在")
	errWrongPassword = errors.New("密码错误")
)

// loginWithDB 校验账号密码，成功返回用户。
func (a *App) loginWithDB(ctx context.Context, username, password string) (User, error) {
	u, hash, err := a.findUserByName(ctx, username)
	if errors.Is(err, sql.ErrNoRows) {
		return u, errUserNotFound
	}
	if err != nil {
		return u, err
	}
	if err := bcrypt.CompareHashAndPassword([]byte(hash), []byte(password)); err != nil {
		return u, errWrongPassword
	}
	a.touchLogin(ctx, u.ID)
	return u, nil
}

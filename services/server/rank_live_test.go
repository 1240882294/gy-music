//go:build live

package main

import (
	"context"
	"testing"
	"time"
)

// 打真实上游验证三家榜单还能不能拉到。
// 上游改接口是常事，发版前跑一次：
//
//	go test -tags live -run TestLiveRanks -v
//
// 默认构建不带这个文件，单测不会碰外网。
func TestLiveRanks(t *testing.T) {
	for _, b := range rankBoards {
		b := b
		t.Run(b.ID, func(t *testing.T) {
			ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
			defer cancel()
			s, err := (&App{}).fetchRank(ctx, b, 20)
			if err != nil {
				t.Fatalf("%s 拉取失败: %v", b.Name, err)
			}
			if len(s.Items) == 0 {
				t.Fatalf("%s 没有歌曲", b.Name)
			}
			first := s.Items[0]
			t.Logf("%-14s pub=%-10s n=%d 首条=%s / %s (%s)", b.Name, s.Pub, len(s.Items),
				first.Title, first.Artist, first.Source)
			if first.Title == "" || first.Source == "" {
				t.Fatalf("%s 首条字段为空: %+v", b.Name, first)
			}
		})
	}
}

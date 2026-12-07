package main

import (
	"reflect"
	"testing"
)

func TestDedupeIDs(t *testing.T) {
	cases := []struct {
		in, want []int64
	}{
		{nil, []int64{}},
		{[]int64{3, 1, 3, 2, 1}, []int64{3, 1, 2}},
		{[]int64{0, -1, 5}, []int64{5}},
	}
	for _, c := range cases {
		got := dedupeIDs(c.in)
		if !reflect.DeepEqual(got, c.want) {
			t.Fatalf("dedupeIDs(%v) = %v, want %v", c.in, got, c.want)
		}
	}
}

//go:build web

package main

import (
	"embed"
	"io/fs"
	"net/http"
)

//go:embed all:dist
var web embed.FS

func assets() http.Handler {
	files, e := fs.Sub(web, "dist")
	must(e)
	return http.FileServer(http.FS(files))
}

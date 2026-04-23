# 游戏排行榜管理系统（HTML + Java，无数据库）

一个简单的排行榜管理系统：
- 前端：`public/index.html`
- 后端：`src/Main.java`（Java 内置 HTTP 服务）
- 数据：保存在内存中，不使用数据库

## 功能
- 查看排行榜（按分数从高到低）
- 新增成绩
- 编辑成绩
- 删除成绩

## 运行方式

1. 编译

```bash
javac -d out src/Main.java
```

2. 运行

```bash
java -cp out Main
```

3. 打开浏览器访问

`http://localhost:8080`

## 说明
- 服务重启后，内存数据会重置。
- 初始会自动生成 3 条演示数据。

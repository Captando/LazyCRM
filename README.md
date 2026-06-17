# Lazy CRM

CRM local simples, feito em Java 21 com Swing e SQLite.

O foco é cadastrar clientes, buscar rapidamente e manter um histórico de contato sem depender de internet, servidor ou login.

## Funcionalidades

- Cadastro de clientes com nome, empresa, telefone, email e situação.
- Busca por nome, empresa, telefone ou email.
- Histórico de anotações por cliente.
- API local para receber clientes e notas via n8n.
- Banco SQLite local em arquivo.
- Interface desktop para Windows, Linux e macOS.
- JAR executável com as dependências empacotadas.

## Requisitos

- Java JDK 21.
- Maven 3.9 ou superior.

No macOS com Homebrew:

```sh
brew install openjdk@21 maven
```

Se o `java` não aparecer no terminal, adicione no `~/.zshrc`:

```sh
export JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
export PATH="/opt/homebrew/opt/openjdk@21/bin:$PATH"
```

Depois rode:

```sh
source ~/.zshrc
```

## Como Compilar

```sh
mvn -q package
```

O arquivo final fica em:

```text
target/lazy-crm.jar
```

## Como Rodar

```sh
java -jar target/lazy-crm.jar
```

Ao abrir, a API local sobe junto em:

```text
http://127.0.0.1:8787
```

Para rodar o teste básico:

```sh
java -jar target/lazy-crm.jar --self-test
```

Saída esperada:

```text
self-test ok
```

## Como Usar

1. Clique em `Novo cliente`.
2. Preencha pelo menos o `Nome do cliente`.
3. Clique em `Salvar cliente`.
4. Use a busca para encontrar clientes por nome, empresa, telefone ou email.
5. Selecione um cliente para ver ou adicionar anotações.
6. Escreva a anotação e clique em `Salvar nota`.

As datas das anotações aparecem no formato `dd/MM/yyyy`.

## API Local para n8n

A API aceita JSON e escuta apenas em `127.0.0.1`.

Rotas:

```text
GET  /api/health
GET  /api/clientes?busca=ana
POST /api/clientes
PUT  /api/clientes/{id}
GET  /api/clientes/{id}/notas
POST /api/clientes/{id}/notas
```

Criar cliente:

```sh
curl -X POST http://127.0.0.1:8787/api/clientes \
  -H 'Content-Type: application/json' \
  -d '{"nome":"Ana Lima","empresa":"ACME","telefone":"11999999999","email":"ana@example.com","situacao":"Novo"}'
```

Atualizar cliente:

```sh
curl -X PUT http://127.0.0.1:8787/api/clientes/1 \
  -H 'Content-Type: application/json' \
  -d '{"telefone":"11888888888","situacao":"Cliente"}'
```

Adicionar anotação:

```sh
curl -X POST http://127.0.0.1:8787/api/clientes/1/notas \
  -H 'Content-Type: application/json' \
  -d '{"texto":"Cliente veio pelo n8n"}'
```

Campos aceitos para cliente:

```json
{
  "nome": "Ana Lima",
  "empresa": "ACME",
  "telefone": "11999999999",
  "email": "ana@example.com",
  "situacao": "Novo"
}
```

Também são aceitos os nomes em inglês: `name`, `company`, `phone`, `status`.

Situações válidas:

```text
Novo
Em contato
Cliente
Inativo
```

### Token Opcional

Para exigir token na API:

```sh
export LAZY_CRM_TOKEN="troque-este-token"
java -jar target/lazy-crm.jar
```

Depois envie no n8n um dos headers:

```text
Authorization: Bearer troque-este-token
```

ou:

```text
X-Lazy-CRM-Token: troque-este-token
```

Para trocar a porta:

```sh
export LAZY_CRM_PORT=8788
java -jar target/lazy-crm.jar
```

## Onde os Dados Ficam

O banco é criado automaticamente em:

```text
~/.lazy-crm/crm.sqlite
```

Para fazer backup, copie esse arquivo com o aplicativo fechado.

Para apagar todos os dados, feche o aplicativo e remova esse arquivo.

## Segurança

Este aplicativo não tem login e não criptografa o banco. Ele foi pensado para uso local simples.

Proteja o computador do usuário com senha e faça backup do arquivo `crm.sqlite` se os dados forem importantes.

## Estrutura

```text
pom.xml
src/main/java/com/lazycrm/LazyCrm.java
```

O projeto evita framework de servidor, JavaFX e camadas extras. Swing e JDBC resolvem a primeira versão.

## Licença

MIT. Veja [LICENSE](LICENSE).

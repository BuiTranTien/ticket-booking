import { Link, useNavigate } from 'react-router'
import { useState, type FormEvent } from 'react'
import { signIn, SignInError, useAuth } from './auth'
import { registerPath, signInNext } from './paths'
import { AuthLayout, SignedInAlready } from './ui'
import { errorMessage } from './useRemote'

/** Email and password sign-in, with a link to register for visitors without an Account. */
export function SignInPage() {
  const navigate = useNavigate()
  const auth = useAuth()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string>()
  const [submitting, setSubmitting] = useState(false)

  if (auth.status === 'signedIn') {
    return <SignedInAlready email={auth.account.email} next={signInNext()} />
  }

  const register = registerPath(signInNext())

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    try {
      await signIn(email, password)
      navigate(signInNext())
    } catch (e) {
      setError(e instanceof SignInError ? e.message : `Could not sign in: ${errorMessage(e)}`)
      setSubmitting(false)
    }
  }

  return (
    <AuthLayout>
      <form className="form" onSubmit={submit}>
        <div>
          <h1>Sign in</h1>
          <p className="auth-switch">
            No account yet?{' '}
            <Link to={register}>
              Register
            </Link>
          </p>
        </div>
        {auth.status === 'signedOut' && auth.notice && (
          <p role="status" className="notice warning">
            {auth.notice}
          </p>
        )}
        <label>
          Email
          <input
            type="email"
            autoComplete="username"
            required
            placeholder="you@example.com"
            value={email}
            onChange={(event) => setEmail(event.target.value)}
          />
        </label>
        <label>
          Password
          <input
            type="password"
            autoComplete="current-password"
            required
            value={password}
            onChange={(event) => setPassword(event.target.value)}
          />
        </label>
        {error && (
          <p role="alert" className="notice danger">
            {error}
          </p>
        )}
        <button type="submit" disabled={submitting}>
          {submitting ? 'Signing in…' : 'Sign in'}
        </button>
      </form>
    </AuthLayout>
  )
}

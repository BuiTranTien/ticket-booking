import { useCallback, useState, type FormEvent } from 'react'
import { FormError } from '../auth'
import { FieldError } from '../FieldError'
import { ErrorState, Icon, Loading, PageHeader } from '../ui'
import { errorMessage, useRemote } from '../useRemote'
import {
  ConflictError,
  createOrganizer,
  fetchAccounts,
  lockAccount,
  unlockAccount,
  type ManagedAccount,
} from './api'
import { formatMoment, roleName } from './format'

/**
 * Account management: every Account with its Role and whether it is locked, locking and unlocking
 * any but an Admin, and creating Organizers. Roles never change.
 */
export function AccountsPage() {
  const load = useCallback((signal: AbortSignal) => fetchAccounts(signal), [])
  const [state, reload] = useRemote(load, 'accounts')
  // Accounts changed here since loading, by id, so a lock shows at once without reloading.
  const [changed, setChanged] = useState<Record<number, ManagedAccount>>({})
  const [created, setCreated] = useState<ManagedAccount[]>([])

  const accounts =
    state.kind === 'loaded'
      ? [...state.value, ...created.filter((c) => !state.value.some((a) => a.id === c.id))].map(
          (account) => changed[account.id] ?? account,
        )
      : []

  return (
    <>
      <PageHeader eyebrow="Admin" title="Accounts" subtitle="Every Account with its Role, and who may sign in." />
      <div className="admin-layout">
        <section className="card">
          <NewOrganizerForm onCreated={(account) => setCreated((list) => [...list, account])} />
        </section>
        <section className="stack">
          <div>
            <h2>All Accounts</h2>
            <p className="hint">
              Locking ends all of the Account&apos;s sessions at once and bars sign-in. Its Holds and Pending Orders run
              to their deadlines, its Tickets stay valid, and a locked Organizer&apos;s Published Events stay on sale.
              Admins cannot be locked.
            </p>
          </div>
          {state.kind === 'loading' && <Loading>Loading Accounts…</Loading>}
          {state.kind === 'failed' && (
            <ErrorState onRetry={reload}>Could not load Accounts: {errorMessage(state.error)}</ErrorState>
          )}
          {state.kind === 'loaded' && (
            <div className="table-card">
              <div className="table-scroll">
                <table className="organizer-table">
                  <thead>
                    <tr>
                      <th scope="col">Name</th>
                      <th scope="col">Email</th>
                      <th scope="col">Role</th>
                      <th scope="col">Status</th>
                      <th scope="col">
                        <span className="visually-hidden">Actions</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {accounts.map((account) => (
                      <AccountRow
                        key={account.id}
                        account={account}
                        onChanged={(updated) => setChanged((all) => ({ ...all, [updated.id]: updated }))}
                      />
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </section>
      </div>
    </>
  )
}

function AccountRow({ account, onChanged }: { account: ManagedAccount; onChanged: (account: ManagedAccount) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()

  async function toggle() {
    setBusy(true)
    setError(undefined)
    try {
      onChanged(await (account.locked ? unlockAccount(account.id) : lockAccount(account.id)))
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <tr>
      <td className="cell-title">{account.fullName}</td>
      <td className="account-email-cell">{account.email}</td>
      <td>
        <span className="badge role">{roleName(account.role)}</span>
      </td>
      <td>
        {account.locked ? (
          <span className="badge status-locked" title={account.lockedAt ? `Locked ${formatMoment(account.lockedAt)}` : undefined}>
            Locked
          </span>
        ) : (
          <span className="badge status-active">Active</span>
        )}
      </td>
      <td>
        {account.role !== 'ADMIN' && (
          <button
            type="button"
            className={account.locked ? 'small' : 'small danger'}
            disabled={busy}
            onClick={() => void toggle()}
          >
            <Icon name={account.locked ? 'unlock' : 'lock'} size={15} />
            {account.locked ? 'Unlock' : 'Lock'}
            <span className="visually-hidden"> {account.email}</span>
          </button>
        )}
        {error && (
          <span role="alert" className="field-error">
            {' '}
            {error}
          </span>
        )}
      </td>
    </tr>
  )
}

/** A new Organizer, who signs in with the temporary password and then changes it. */
function NewOrganizerForm({ onCreated }: { onCreated: (account: ManagedAccount) => void }) {
  const [email, setEmail] = useState('')
  const [fullName, setFullName] = useState('')
  const [temporaryPassword, setTemporaryPassword] = useState('')
  const [error, setError] = useState<FormError>()
  const [created, setCreated] = useState<ManagedAccount>()
  const [submitting, setSubmitting] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    setCreated(undefined)
    try {
      const organizer = await createOrganizer({ email, fullName, temporaryPassword })
      setEmail('')
      setFullName('')
      setTemporaryPassword('')
      setCreated(organizer)
      onCreated(organizer)
    } catch (e) {
      if (e instanceof ConflictError) {
        setError(new FormError(e.message, { email: ['is already taken by another account'] }))
      } else {
        setError(e instanceof FormError ? e : new FormError(`Could not create the Organizer: ${errorMessage(e)}`))
      }
    } finally {
      setSubmitting(false)
    }
  }

  const fields = error?.fieldErrors ?? {}
  return (
    <form className="form" onSubmit={submit} noValidate>
      <h2 className="card-title">
        <Icon name="plus" />
        New Organizer
      </h2>
      <label>
        Email
        <input
          type="email"
          autoComplete="off"
          required
          value={email}
          aria-invalid={fields.email ? true : undefined}
          aria-describedby="organizer-email-error"
          onChange={(event) => setEmail(event.target.value)}
        />
        <FieldError id="organizer-email-error" label="Email" messages={fields.email} />
      </label>
      <label>
        Full name
        <input
          type="text"
          autoComplete="off"
          required
          value={fullName}
          aria-invalid={fields.fullName ? true : undefined}
          aria-describedby="organizer-name-error"
          onChange={(event) => setFullName(event.target.value)}
        />
        <FieldError id="organizer-name-error" label="Full name" messages={fields.fullName} />
      </label>
      <label>
        Temporary password
        <input
          type="text"
          autoComplete="off"
          required
          minLength={8}
          value={temporaryPassword}
          aria-invalid={fields.temporaryPassword ? true : undefined}
          aria-describedby="organizer-password-hint organizer-password-error"
          onChange={(event) => setTemporaryPassword(event.target.value)}
        />
        <span id="organizer-password-hint" className="field-hint">
          At least 8 characters. Give it to the Organizer, who signs in with it and then changes it.
        </span>
        <FieldError id="organizer-password-error" label="Temporary password" messages={fields.temporaryPassword} />
      </label>
      {error && (
        <p role="alert" className="notice danger">
          {error.message}
        </p>
      )}
      {created && (
        <p role="status" className="notice success">
          Organizer {created.fullName} ({created.email}) has been created.
        </p>
      )}
      <button type="submit" disabled={submitting}>
        {submitting ? 'Creating…' : 'Create Organizer'}
      </button>
    </form>
  )
}
